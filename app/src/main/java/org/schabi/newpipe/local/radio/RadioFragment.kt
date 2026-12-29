package org.schabi.newpipe.local.radio

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.MenuHost
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.RadioBrowseOrigin
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.views.NewPipeEditText

class RadioFragment : Fragment(R.layout.fragment_radio) {
    private val playlistTransfer = RadioPlaylistTransfer(this, ::showSaved)
    private val libraryManagement = RadioLibraryManagement(this, { savedOnly }, ::refreshLibraryPresentation)
    private var filters = RadioFilters()
    private var savedOnly = false
    private var searchJob: Job? = null
    private var savedIndicatorsJob: Job? = null
    private lateinit var nameInput: NewPipeEditText
    private lateinit var clearFilters: View
    private lateinit var savedButton: Button
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var stationList: RecyclerView
    private lateinit var header: AppBarLayout
    private lateinit var stations: RadioStationAdapter
    private lateinit var preferences: SharedPreferences
    private lateinit var filterPreferences: RadioFilterPreferences
    private var profileId = ""
    private var directoryResults: List<RadioStation>? = null
    private var findTarget: RadioStationFinder.Target? = null
    private var bulkDialog: androidx.appcompat.app.AlertDialog? = null
    private var statusRows = emptyList<RadioStation>()
    private var statusMessage = R.string.radio_loading
    private var statusArtwork = emptyMap<String, File>()
    private val availability = org.schabi.newpipe.local.stations.StationAvailabilityPanel(this) {
        if (view != null) showStations(statusRows, statusMessage, false, statusArtwork)
    }
    private val savedListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == profileId && view != null) refreshLibraryPresentation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playlistTransfer.onCreate(savedInstanceState)
        libraryManagement.onCreate(savedInstanceState)
        val context = requireContext()
        profileId = ProfileManager.getActiveProfileId(context)
        filterPreferences = RadioFilterPreferences(context)
        filters = filterPreferences.read(profileId).copy(name = savedInstanceState?.getString("name").orEmpty())
        savedOnly = savedInstanceState?.getBoolean("savedOnly") == true
        findTarget = findTarget?.takeIf { it.profileId == profileId }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        playlistTransfer.onViewCreated()
        org.schabi.newpipe.shortcuts.LauncherShortcuts.installMenu(this) {
            org.schabi.newpipe.shortcuts.LauncherShortcutTarget.radioPage(requireContext())
        }
        val context = requireContext()
        preferences = context.getSharedPreferences(RadioStationStore.PREFERENCES, Context.MODE_PRIVATE)
        header = view.findViewById(R.id.radio_header)
        val search = view.findViewById<View>(R.id.radio_search)
        nameInput = view.findViewById<NewPipeEditText>(R.id.radio_search_input).apply {
            setText(state?.getString("nameDraft") ?: this@RadioFragment.filters.name)
            search.isVisible = !text.isNullOrBlank()
            doAfterTextChanged {
                search.isVisible = !it.isNullOrBlank()
                if (it.isNullOrBlank() && this@RadioFragment.filters.name.isNotEmpty()) {
                    findTarget = null
                    this@RadioFragment.filters = this@RadioFragment.filters.copy(name = "")
                    if (savedOnly) directoryResults = null else loadDirectory()
                }
            }
            setOnEditorActionListener { _, action, _ ->
                if (action != EditorInfo.IME_ACTION_SEARCH || text.isNullOrBlank()) return@setOnEditorActionListener false
                startSearch()
                true
            }
        }
        search.setOnClickListener { startSearch() }
        clearFilters = view.findViewById<View>(R.id.radio_clear_filters).apply {
            setOnClickListener {
                applyFilters(filters.copy(country = "", language = "", genre = ""))
            }
        }
        updateFilterControls()
        view.findViewById<View>(R.id.radio_filters).setOnClickListener { showFilters() }
        savedButton = view.findViewById<Button>(R.id.radio_saved).apply {
            setOnClickListener { toggleSaved() }
        }
        view.findViewById<View>(R.id.radio_add).setOnClickListener { showAddStation() }
        view.findViewById<View>(R.id.radio_station_status).setOnClickListener {
            if (canBrowseGenres(profileId) && searchJob?.isActive != true) {
                // Use the current results, not the adapter's asynchronously committed list.
                // Status filtering must not prevent rechecking other search matches.
                availability.show(
                    statusRows.map { org.schabi.newpipe.local.stations.StationCheckEntry(it.url, it.name, listOf(it.url)) },
                    profileId
                )
            }
        }
        status = view.findViewById(R.id.radio_status)
        progress = view.findViewById(R.id.radio_progress)
        stations = RadioStationAdapter(::play, ::showStationActions)
        stationList = view.findViewById<RecyclerView>(R.id.radio_stations).apply {
            org.schabi.newpipe.views.JumpToTop.attach(this)
            adapter = stations
        }
        libraryManagement.onViewCreated()
        preferences.registerOnSharedPreferenceChangeListener(savedListener)
        refreshSavedIndicators()
        if (findTarget != null) {
            loadTarget()
        } else if (savedOnly) {
            showSaved()
        } else {
            loadDirectory()
        }
    }

    override fun onResume() {
        super.onResume()
        playlistTransfer.onResume()
        libraryManagement.checkProfile()
        ThemeHelper.setTitleToAppCompatActivity(activity, getString(R.string.live_radio))
        val active = ProfileManager.getActiveProfileId(requireContext())
        if (active != profileId) {
            findTarget = null
            bulkDialog?.dismiss()
            availability.retire()
            statusRows = emptyList()
            statusArtwork = emptyMap()
            profileId = active
            stations.updateArtwork(emptyMap())
            stations.updateSavedUrls(emptySet())
            refreshSavedIndicators()
            filters = filterPreferences.read(active)
            directoryResults = null
            nameInput.setText("")
            updateFilterControls()
            if (savedOnly) showSaved() else loadDirectory()
            return
        }
        // A station reveal is temporary, not a synchronized preference update.
        if (findTarget != null) return
        val synced = filterPreferences.read(profileId).copy(name = filters.name)
        if (synced != filters) {
            filters = synced
            directoryResults = null
            updateFilterControls()
            if (!savedOnly) loadDirectory()
        }
    }

    override fun onStop() {
        availability.cancel()
        super.onStop()
    }

    override fun onDestroyView() {
        playlistTransfer.onDestroyView()
        libraryManagement.onDestroyView()
        bulkDialog?.dismiss()
        bulkDialog = null
        availability.retire()
        statusRows = emptyList()
        statusArtwork = emptyMap()
        preferences.unregisterOnSharedPreferenceChangeListener(savedListener)
        searchJob?.cancel()
        savedIndicatorsJob?.cancel()
        stationList.adapter = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        playlistTransfer.onSaveInstanceState(outState)
        libraryManagement.onSaveInstanceState(outState)
        if (findTarget == null) {
            outState.putString("name", filters.name)
            outState.putString("nameDraft", if (::nameInput.isInitialized) nameInput.text.toString() else filters.name)
        }
        outState.putBoolean("savedOnly", savedOnly)
    }

    private fun startSearch() {
        ViewCompat.getWindowInsetsController(nameInput)?.hide(WindowInsetsCompat.Type.ime())
        nameInput.clearFocus()
        applyFilters(filters.copy(name = nameInput.text.toString().trim()))
    }

    private fun applyFilters(query: RadioFilters) {
        findTarget = null
        if (query.copy(name = filters.name) != filters) {
            filterPreferences.save(profileId, query)
        }
        filters = query
        updateFilterControls()
        savedOnly = false
        loadDirectory()
    }

    private fun updateFilterControls() {
        clearFilters.isEnabled = filters.country.isNotBlank() || filters.language.isNotBlank() || filters.genre.isNotBlank()
    }

    private fun loadTarget() {
        val target = findTarget ?: return
        searchJob?.cancel()
        directoryResults = null
        progress.isVisible = true
        showStations(emptyList(), R.string.radio_loading)
        val context = requireContext().applicationContext
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    if (ProfileManager.getActiveProfileId(context) != target.profileId) return@withContext null
                    val store = RadioStationStore(context, target.profileId)
                    val order = store.sortOrder()
                    RadioStationFinder.locate(target, order.arrange(store.read()), order) { query ->
                        if (ProfileManager.getActiveProfileId(context) != target.profileId) throw IOException("Profile changed")
                        RadioDirectory.search(query)
                    }
                }
            } catch (_: IOException) {
                null
            }
            if (findTarget !== target || profileId != target.profileId ||
                ProfileManager.getActiveProfileId(context) != target.profileId
            ) {
                return@launch
            }
            progress.isVisible = false
            if (result == null) {
                showStations(emptyList(), R.string.radio_directory_failed)
                return@launch
            }
            savedOnly = result.saved
            result.query?.let { filters = it }
            nameInput.setText(filters.name)
            updateFilterControls()
            savedButton.setText(if (savedOnly) R.string.radio_directory else R.string.radio_saved)
            (requireActivity() as MenuHost).invalidateMenu()
            directoryResults = result.stations.takeUnless { savedOnly }
            val message = when {
                target.indexIn(result.stations) < 0 -> R.string.radio_find_station_missing
                result.order == RadioSavedSortOrder.NAME -> R.string.radio_saved_sorted_hint
                savedOnly -> R.string.radio_saved_station_hint
                else -> R.string.radio_station_hint
            }
            showStations(result.stations, message)
        }
    }

    private fun loadDirectory() {
        searchJob?.cancel()
        directoryResults = null
        savedButton.setText(R.string.radio_saved)
        (requireActivity() as MenuHost).invalidateMenu()
        progress.isVisible = true
        showStations(emptyList(), R.string.radio_loading)
        val query = filters
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            val results = try {
                withContext(Dispatchers.IO) { RadioDirectory.search(query) }
            } catch (_: IOException) {
                null
            }
            progress.isVisible = false
            directoryResults = results
            when {
                results == null -> showStations(emptyList(), R.string.radio_directory_failed)
                results.isEmpty() -> showStations(results, R.string.radio_no_results)
                else -> showStations(results, R.string.radio_station_hint)
            }
        }
    }

    private fun toggleSaved() {
        val wasFinding = findTarget != null
        findTarget = null
        if (wasFinding) {
            searchJob?.cancel()
            directoryResults = null
        }
        if (savedOnly) {
            savedOnly = false
            val results = directoryResults
            if (results == null) {
                loadDirectory()
            } else {
                savedButton.setText(R.string.radio_saved)
                (requireActivity() as MenuHost).invalidateMenu()
                showStations(results, if (results.isEmpty()) R.string.radio_no_results else R.string.radio_station_hint)
            }
        } else {
            showSaved()
        }
    }

    private fun refreshLibraryPresentation() {
        if (!canBrowseGenres(profileId)) return
        refreshSavedIndicators()
        if (savedOnly) loadSaved(resetScroll = false)
    }

    private fun refreshSavedIndicators() {
        savedIndicatorsJob?.cancel()
        val target = profileId
        val context = requireContext().applicationContext
        savedIndicatorsJob = viewLifecycleOwner.lifecycleScope.launch {
            val urls = withContext(Dispatchers.IO) {
                RadioStationStore(context, target).read().mapTo(hashSetOf()) { it.url }
            }
            if (canBrowseGenres(target)) stations.updateSavedUrls(urls)
        }
    }

    private fun showSaved() = loadSaved(resetScroll = true)

    private fun loadSaved(resetScroll: Boolean) {
        searchJob?.cancel()
        savedOnly = true
        savedButton.setText(R.string.radio_directory)
        (requireActivity() as MenuHost).invalidateMenu()
        progress.isVisible = true
        val context = requireContext()
        val target = profileId
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            val (saved, order, artwork) = withContext(Dispatchers.IO) {
                val store = RadioStationStore(context, target)
                val order = store.sortOrder()
                val saved = order.arrange(store.read())
                val files = RadioArtworkFiles(context, target)
                val artwork = saved.mapNotNull { station ->
                    files.existingFile(station.url)?.let { station.url to it }
                }.toMap()
                Triple(saved, order, artwork)
            }
            if (profileId == target && ProfileManager.getActiveProfileId(context) == target) {
                progress.isVisible = false
                showStations(
                    saved,
                    when {
                        saved.isEmpty() -> R.string.radio_no_saved
                        order == RadioSavedSortOrder.NAME -> R.string.radio_saved_sorted_hint
                        else -> R.string.radio_saved_station_hint
                    },
                    resetScroll,
                    artwork
                )
            }
        }
    }

    private fun showStations(
        items: List<RadioStation>,
        message: Int,
        resetScroll: Boolean = true,
        artwork: Map<String, File> = emptyMap()
    ) {
        statusRows = items
        statusMessage = message
        statusArtwork = artwork
        val visible = availability.filtered(items) { it.url }
        stations.updateArtwork(artwork)
        stations.updateAvailability(availability.snapshot())
        status.text = when {
            message == R.string.radio_loading || message == R.string.radio_directory_failed -> getString(message)

            availability.isFiltered() -> getString(R.string.station_status_count, visible.size, items.size)

            else -> {
                val count = resources.getQuantityString(R.plurals.radio_station_count, items.size, items.size)
                getString(R.string.radio_count_message, count, getString(message))
            }
        }
        val canRetry = message == R.string.radio_directory_failed
        status.setOnClickListener(
            if (canRetry) {
                View.OnClickListener {
                    if (findTarget != null) loadTarget() else loadDirectory()
                }
            } else {
                null
            }
        )
        status.isClickable = canRetry
        val reveal = findTarget
        stations.submitList(visible) {
            if (view != null && findTarget === reveal &&
                ProfileManager.getActiveProfileId(requireContext()) == profileId
            ) {
                val position = reveal?.indexIn(stations.currentList) ?: -1
                if (position >= 0) {
                    stationList.scrollToPosition(position)
                } else if (resetScroll) {
                    stationList.scrollToPosition(0)
                }
            }
        }
        if (resetScroll) header.setExpanded(true, false)
    }

    private fun showStationActions(station: RadioStation) {
        val target = profileId
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val (saved, order) = withContext(Dispatchers.IO) {
                val store = RadioStationStore(context, target)
                store.read() to store.sortOrder()
            }
            if (!canBrowseGenres(target)) return@launch
            showStationActions(station, saved, order, target)
        }
    }

    private fun showStationActions(station: RadioStation, saved: List<RadioStation>, order: RadioSavedSortOrder, target: String) {
        val index = saved.indexOfFirst { it.url == station.url }
        val exists = index >= 0
        val latest = saved.getOrNull(index) ?: station
        val actions = mutableListOf<Pair<Int, () -> Unit>>(
            (if (exists) R.string.radio_remove_saved else R.string.radio_save_station) to {
                libraryManagement.favorite(station, !exists, target)
            }
        )
        actions += R.string.station_bulk_save to { showBulkStations(station, true, target) }
        actions += R.string.station_bulk_unsave to { showBulkStations(station, false, target) }
        if (exists && latest.canEditSavedMetadata) {
            actions += R.string.radio_edit_station to { libraryManagement.showEdit(latest, target) }
            actions += R.string.radio_choose_local_artwork to { libraryManagement.chooseArtwork(latest, target) }
            actions += R.string.radio_remove_local_artwork to { libraryManagement.removeArtwork(latest.url, target) }
        }
        if (savedOnly && order == RadioSavedSortOrder.MANUAL) {
            if (index > 0) actions += R.string.radio_station_move_up to { libraryManagement.move(station.url, RadioStationMove.UP, target) }
            if (index >= 0 && index < saved.lastIndex) actions += R.string.radio_station_move_down to { libraryManagement.move(station.url, RadioStationMove.DOWN, target) }
        }
        if (RadioStationGenres.values(station).isNotEmpty()) {
            actions += R.string.radio_view_genres to {
                if (canBrowseGenres(target)) {
                    RadioStationGenres.show(requireContext(), station) { genre ->
                        if (canBrowseGenres(target)) {
                            // A genre selected from a saved station starts a fresh directory
                            // search; a prior name/country/language must not hide its matches.
                            applyFilters(RadioFilters(genre = genre))
                            nameInput.setText("")
                            nameInput.clearFocus()
                            ViewCompat.getWindowInsetsController(nameInput)?.hide(WindowInsetsCompat.Type.ime())
                        }
                    }
                }
            }
        }
        actions += R.string.launcher_shortcut_add to {
            org.schabi.newpipe.shortcuts.LauncherShortcuts.request(
                this,
                org.schabi.newpipe.shortcuts.LauncherShortcutTarget.radio(station),
                target
            )
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(latest.name)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, index ->
                if (ProfileManager.getActiveProfileId(requireContext()) == target) actions[index].second()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showBulkStations(first: RadioStation, save: Boolean, target: String) {
        if (!canBrowseGenres(target)) return
        val visible = stations.currentList.distinctBy { it.url }
        if (visible.isEmpty()) return
        bulkDialog?.dismiss()
        val dialog = org.schabi.newpipe.local.stations.StationBulkSelectionDialog.create(
            requireContext(),
            visible.map { it.name }.toTypedArray(),
            visible.indexOfFirst { it.url == first.url },
            save
        ) { selection ->
            if (!canBrowseGenres(target)) return@create
            val current = stations.currentList.mapTo(hashSetOf()) { it.url }
            val chosen = visible.filterIndexed { index, item -> selection[index] && item.url in current }
            if (chosen.isNotEmpty()) libraryManagement.favoriteMany(chosen, save, target)
        }
        bulkDialog = dialog
        dialog.setOnDismissListener { if (bulkDialog === dialog) bulkDialog = null }
        dialog.show()
    }

    private fun canBrowseGenres(target: String): Boolean = isAdded && view != null && profileId == target &&
        ProfileManager.getActiveProfileId(requireContext()) == target

    private fun showFilters() {
        var draft = filters
        val content = layoutInflater.inflate(R.layout.dialog_radio_filters, null)
        val picker = RadioFilterPicker(layoutInflater, viewLifecycleOwner.lifecycleScope)

        fun bind(id: Int, filter: RadioFilter, value: () -> String, select: (String) -> Unit) {
            val button = content.findViewById<Button>(id)
            fun updateLabel() {
                button.text = getString(R.string.radio_filter_value, getString(filter.title), picker.label(filter, value()))
            }
            updateLabel()
            button.setOnClickListener {
                picker.show(filter, value()) {
                    select(it)
                    updateLabel()
                }
            }
        }

        bind(R.id.radio_pick_country, RadioFilter.COUNTRY, { draft.country }) { draft = draft.copy(country = it) }
        bind(R.id.radio_pick_language, RadioFilter.LANGUAGE, { draft.language }) { draft = draft.copy(language = it) }
        bind(R.id.radio_pick_genre, RadioFilter.GENRE, { draft.genre }) { draft = draft.copy(genre = it) }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.radio_filters)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> applyFilters(draft) }
            .show()
    }

    private fun showAddStation() {
        val target = profileId
        val name = input(R.string.radio_station_name)
        val address = input(R.string.radio_stream_url).apply {
            editText?.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.radio_add_url)
            .setView(dialogInputs(name, address))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok, null)
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val title = name.editText?.text.toString().trim()
            val url = secureRadioUrl(address.editText?.text.toString())
            when {
                title.isEmpty() -> name.error = getString(R.string.radio_station_name_required)

                url == null -> address.error = getString(R.string.radio_https_required)

                else -> {
                    if (canBrowseGenres(target)) {
                        libraryManagement.favorite(
                            RadioStation(title, url, hls = isRadioHls(url), source = DirectStreamDescriptor.Source.CUSTOM),
                            true,
                            target
                        )
                    }
                    dialog.dismiss()
                }
            }
        }
    }

    private fun input(label: Int, value: String = "") = (layoutInflater.inflate(R.layout.dialog_radio_input, null, false) as TextInputLayout).apply {
        hint = getString(label)
        editText?.setText(value)
    }

    private fun dialogInputs(vararg fields: TextInputLayout) = ScrollView(requireContext()).apply {
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (24 * resources.displayMetrics.density).toInt()
                setPaddingRelative(padding, 0, padding, 0)
                fields.forEach {
                    addView(
                        it,
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = padding / 2
                        }
                    )
                }
            }
        )
    }

    private fun play(station: RadioStation) {
        if (ProfileManager.getActiveProfileId(requireContext()) != profileId) return
        val origin = if (savedOnly) null else RadioBrowseOrigin(filters.country, filters.language, filters.genre)
        val queue = RadioPlaybackQueue.create(stations.currentList, station, profileId, origin) ?: return
        NavigationHelper.playOnBackgroundPlayer(requireContext(), queue, false)
    }

    companion object {
        internal fun forStation(target: RadioStationFinder.Target): RadioFragment = RadioFragment().apply {
            findTarget = target
        }
    }
}
