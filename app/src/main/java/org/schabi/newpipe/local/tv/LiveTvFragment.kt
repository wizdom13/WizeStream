package org.schabi.newpipe.local.tv

import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.views.NewPipeEditText

class LiveTvFragment : Fragment(R.layout.fragment_live_tv) {
    private var library = TvLibrary()
    private var profile = ""
    private var query = ""
    private var group = ""
    private var sourceId: String? = null
    private var directoriesOnly = false
    private var favoritesOnly = false
    private val availability = org.schabi.newpipe.local.stations.StationAvailabilityPanel(this, ::render)
    private var work: Job? = null
    private var channels: TvChannelAdapter? = null
    private var status: TextView? = null
    private var progress: View? = null
    private var ready = false
    private var libraryReady = false
    private var generation = 0
    private var stateProfile: String? = null
    private val refreshAttempts = mutableMapOf<String, Long>()
    private val dialogs = mutableListOf<androidx.appcompat.app.AlertDialog>()
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || !libraryReady) return@registerForActivityResult
        val context = context ?: return@registerForActivityResult
        val target = profile
        runWork {
            val imported = withContext(Dispatchers.IO) {
                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0)?.take(128) else null
                }.orEmpty().ifBlank { context.getString(R.string.tv_playlists) }
                val result = context.contentResolver.openInputStream(uri)?.use { M3uParser.parse(TvPlaylistLoader.read(it)) }
                    ?: throw IOException("Cannot read playlist")
                name to result
            }
            addPlaylist(TvPlaylist(UUID.randomUUID().toString(), imported.first, null, imported.second.channels), imported.second.skipped, target)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        stateProfile = state?.getString("profile")
        query = state?.getString("query").orEmpty()
        group = state?.getString("group").orEmpty()
        sourceId = state?.getString("source")
        directoriesOnly = state?.getBoolean("directoriesOnly") == true
        favoritesOnly = state?.getBoolean("favorites") == true
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        org.schabi.newpipe.shortcuts.LauncherShortcuts.installMenu(this) {
            org.schabi.newpipe.shortcuts.LauncherShortcutTarget.tvPage(requireContext())
        }
        status = view.findViewById(R.id.tv_status)
        progress = view.findViewById(R.id.tv_progress)
        channels = TvChannelAdapter({ play(it) }, ::channelActions)
        view.findViewById<RecyclerView>(R.id.tv_stations).adapter = channels
        org.schabi.newpipe.views.JumpToTop.attach(view.findViewById(R.id.tv_stations))
        view.findViewById<View>(R.id.tv_station_status).setOnClickListener {
            if (ownsLibrary(profile) && work?.isActive != true) {
                availability.show(
                    currentCandidates().map { org.schabi.newpipe.local.stations.StationCheckEntry(it.url, it.name, it.urls) },
                    profile
                )
            }
        }
        val input = view.findViewById<NewPipeEditText>(R.id.tv_search_input)
        val search = view.findViewById<View>(R.id.tv_search)
        input.setText(query)
        search.isVisible = !input.text.isNullOrBlank()
        input.doAfterTextChanged {
            search.isVisible = !it.isNullOrBlank()
            query = it?.toString().orEmpty()
            render()
        }
        fun submitSearch() {
            ViewCompat.getWindowInsetsController(input)?.hide(WindowInsetsCompat.Type.ime())
            input.clearFocus()
            render()
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH || input.text.isNullOrBlank()) return@setOnEditorActionListener false
            submitSearch()
            true
        }
        search.setOnClickListener { submitSearch() }
        view.findViewById<View>(R.id.tv_groups).setOnClickListener { chooseGroup() }
        view.findViewById<View>(R.id.tv_clear_filters).setOnClickListener {
            group = ""
            sourceId = null
            directoriesOnly = false
            favoritesOnly = false
            input.setText("")
            render()
        }
        view.findViewById<View>(R.id.tv_favorites).setOnClickListener {
            favoritesOnly = !favoritesOnly
            render()
        }
        view.findViewById<View>(R.id.tv_add).setOnClickListener { addUrl() }
        view.findViewById<View>(R.id.tv_import_file).setOnClickListener { importFile.launch(arrayOf("*/*")) }
        view.findViewById<View>(R.id.tv_playlists).setOnClickListener { choosePlaylist() }
        view.findViewById<View>(R.id.tv_manage_playlists).setOnClickListener { managePlaylists() }
        view.findViewById<View>(R.id.tv_browse).setOnClickListener {
            val target = profile
            val previous = library.playlists.asReversed().firstNotNullOfOrNull { TvDirectory.selection(requireContext(), it) }
            TvDirectoryPicker(layoutInflater, ::trackDialog).show(previous) { selection ->
                if (!ready || target != profile || ProfileManager.getActiveProfileId(requireContext()) != target) return@show
                runWork(R.string.tv_directory_error) {
                    val loaded = withContext(Dispatchers.IO) { TvDirectory.load(selection) }
                    addPlaylist(loaded.first, loaded.second, target)
                    if (target == profile) {
                        sourceId = selection.id
                        directoriesOnly = false
                        group = ""
                        favoritesOnly = false
                        input.setText("")
                        render()
                        status?.text = getString(R.string.tv_imported, loaded.first.channels.size, loaded.second)
                    }
                }
            }
        }
        ready = true
        viewLifecycleOwner.lifecycleScope.launch {
            TvPlaylistStore.changes.collectLatest { changedProfile ->
                if (!libraryReady || changedProfile != profile) return@collectLatest
                val target = profile
                val context = context ?: return@collectLatest
                val current = try {
                    withContext(Dispatchers.IO) { TvPlaylistStore(context, target).read() }
                } catch (_: IOException) {
                    return@collectLatest
                }
                if (ready && profile == target && ProfileManager.getActiveProfileId(context) == target) {
                    library = current
                    render()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ThemeHelper.setTitleToAppCompatActivity(activity, getString(R.string.live_tv))
        val active = ProfileManager.getActiveProfileId(requireContext())
        if (active != profile || !libraryReady) {
            if (profile.isNotEmpty() && profile != active || stateProfile != null && stateProfile != active) {
                query = ""
                group = ""
                sourceId = null
                directoriesOnly = false
                favoritesOnly = false
            }
            dialogs.toList().forEach { it.dismiss() }
            availability.retire()
            profile = active
            stateProfile = active
            libraryReady = false
            library = TvLibrary()
            view?.findViewById<NewPipeEditText>(R.id.tv_search_input)?.setText(query)
            val context = requireContext()
            runWork {
                library = withContext(Dispatchers.IO) { TvPlaylistStore(context, active).read() }
                libraryReady = true
                render()
                refreshDirectoryCache(active)
            }
        } else {
            setActionsEnabled(work?.isActive != true)
            render()
            if (work?.isActive != true && directoryRefreshDue(active)) runWork { refreshDirectoryCache(active) }
        }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString("profile", profile)
        state.putString("query", query)
        state.putString("group", group)
        state.putString("source", sourceId)
        state.putBoolean("directoriesOnly", directoriesOnly)
        state.putBoolean("favorites", favoritesOnly)
    }

    override fun onStop() {
        availability.cancel()
        super.onStop()
    }

    override fun onDestroyView() {
        ready = false
        availability.retire()
        view?.findViewById<RecyclerView>(R.id.tv_stations)?.adapter = null
        channels = null
        status = null
        progress = null
        dialogs.toList().forEach { it.dismiss() }
        work?.cancel()
        work = null
        super.onDestroyView()
    }

    private fun runWork(@androidx.annotation.StringRes errorMessage: Int = R.string.tv_error, action: suspend () -> Unit) {
        work?.cancel()
        val request = ++generation
        work = viewLifecycleOwner.lifecycleScope.launch {
            progress?.isVisible = true
            setActionsEnabled(false)
            status?.setText(R.string.tv_loading)
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: TvPlaylistLimitException) {
                if (request == generation) status?.setText(R.string.tv_limit_error)
            } catch (_: IOException) {
                if (request == generation) status?.setText(errorMessage)
            } catch (_: SecurityException) {
                if (request == generation) status?.setText(R.string.tv_error)
            } finally {
                if (ready && request == generation) {
                    progress?.isVisible = false
                    setActionsEnabled(libraryReady)
                }
            }
        }
    }

    private fun setActionsEnabled(enabled: Boolean) {
        listOf(R.id.tv_browse, R.id.tv_add, R.id.tv_import_file, R.id.tv_playlists, R.id.tv_manage_playlists, R.id.tv_groups, R.id.tv_favorites, R.id.tv_clear_filters, R.id.tv_station_status).forEach {
            view?.findViewById<View>(it)?.isEnabled = enabled
        }
    }

    private fun selectedPlaylists(): List<TvPlaylist> = library.selectedPlaylists(requireContext(), sourceId, directoriesOnly)

    // Apply the same search and library selection as rendering, before status filtering.
    private fun currentCandidates() = combineTvChannels(selectedPlaylists().flatMap { it.channelsWithOrigins() }).filter {
        (group.isEmpty() || group in it.group.split(';').map(String::trim)) && (!favoritesOnly || it.urls.any(library.favorites::contains)) &&
            org.schabi.newpipe.local.search.ContextualSearchHelper.matches(query, it.name, it.group)
    }

    private fun render() {
        if (!ready) return
        if (sourceId != null && library.playlists.none { it.id == sourceId }) {
            sourceId = null
            group = ""
        }
        val candidates = currentCandidates()
        val visible = availability.filtered(candidates) { it.url }
        channels?.updateAvailability(availability.snapshot())
        channels?.submitList(visible)
        status?.text = when {
            library.playlists.isEmpty() -> getString(R.string.tv_empty)
            availability.isFiltered() -> getString(R.string.station_status_count, visible.size, candidates.size)
            visible.isEmpty() -> getString(R.string.tv_no_matches)
            else -> getString(R.string.tv_channels_hint, visible.size)
        }
        view?.findViewById<TextView>(R.id.tv_playlists)?.text = when {
            directoriesOnly -> getString(R.string.tv_directory_only)
            else -> library.playlists.firstOrNull { it.id == sourceId }?.name ?: getString(R.string.tv_all_channels)
        }
        view?.findViewById<TextView>(R.id.tv_favorites)?.setText(if (favoritesOnly) R.string.tv_all_channels else R.string.tv_favorites)
    }

    private suspend fun persist(target: String = profile, transform: (TvLibrary) -> TvLibrary) {
        val context = requireContext()
        val next = withContext(Dispatchers.IO) {
            TvPlaylistStore(context, target).update { current ->
                if (ProfileManager.getActiveProfileId(context) == target && ProfileManager.getProfile(context, target) != null) transform(current) else current
            }
        }
        if (target == profile && ProfileManager.getActiveProfileId(context) == target) {
            library = next
            render()
        }
    }

    private suspend fun addPlaylist(playlist: TvPlaylist, skipped: Int, target: String) {
        if (target != profile) return
        persist(target) { it.withPlaylist(playlist) }
        if (target == profile) status?.text = getString(R.string.tv_imported, playlist.channels.size, skipped)
    }

    private fun directoryRefreshDue(target: String): Boolean {
        val now = System.currentTimeMillis()
        val last = refreshAttempts[target]
        if (last != null && now >= last && now - last < 60 * 60 * 1000L) return false
        return library.playlists.any { TvDirectory.stale(it, now) && TvDirectory.selection(requireContext(), it) != null }
    }

    private suspend fun refreshDirectoryCache(target: String) {
        if (!directoryRefreshDue(target)) return
        val now = System.currentTimeMillis()
        val pending = library.playlists.filter { TvDirectory.stale(it, now) }.mapNotNull { TvDirectory.selection(requireContext(), it) }
        refreshAttempts[target] = now
        val limit = Semaphore(2)
        val results = coroutineScope {
            pending.map { selection ->
                async(Dispatchers.IO) {
                    limit.withPermit {
                        try {
                            TvDirectory.load(selection).first
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: IOException) {
                            null
                        }
                    }
                }
            }.awaitAll()
        }
        if (target != profile || ProfileManager.getActiveProfileId(requireContext()) != target) return
        if (results.any { it != null }) {
            persist(target) { current -> results.filterNotNull().fold(current) { next, playlist -> next.withPlaylist(playlist) } }
        } else {
            render()
        }
        if (results.any { it == null }) status?.setText(R.string.tv_directory_cached)
    }

    private fun addUrl() {
        val name = layoutInflater.inflate(R.layout.dialog_radio_input, null) as TextInputLayout
        name.hint = getString(R.string.tv_playlist_name)
        val address = layoutInflater.inflate(R.layout.dialog_radio_input, null) as TextInputLayout
        address.hint = getString(R.string.tv_playlist_url)
        address.editText?.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        val content = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(name)
            addView(address)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tv_add_url).setView(content)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.ok, null).showTracked()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val title = name.editText?.text.toString().trim().take(128)
            val url = tvUrl(address.editText?.text.toString())
            when {
                title.isBlank() -> name.error = getString(R.string.tv_name_required)

                url == null -> address.error = getString(R.string.tv_https_required)

                else -> {
                    val target = profile
                    dialog.dismiss()
                    runWork {
                        val result = withContext(Dispatchers.IO) { TvPlaylistLoader.load(url, title) }
                        addPlaylist(TvPlaylist(UUID.randomUUID().toString(), title, result.first, result.second.channels), result.second.skipped, target)
                    }
                }
            }
        }
    }

    private fun chooseGroup() {
        val options = selectedPlaylists().flatMap { it.channels }.flatMap { it.group.split(';') }.map(String::trim).filter { it.isNotEmpty() }.distinct().sorted()
        val labels = listOf(getString(R.string.tv_all_channels)) + options
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tv_groups)
            .setSingleChoiceItems(labels.toTypedArray(), options.indexOf(group) + 1) { dialog, index ->
                group = if (index == 0) "" else options[index - 1]
                dialog.dismiss()
                render()
            }
            .setNegativeButton(R.string.cancel, null).showTracked()
    }

    private fun ownsLibrary(target: String): Boolean = ready && libraryReady && profile == target &&
        ProfileManager.getActiveProfileId(requireContext()) == target

    private fun choosePlaylist() {
        val target = profile
        val options = library.playlists
        val labels = listOf(getString(R.string.tv_all_channels), getString(R.string.tv_directory_only)) + options.map { it.name }
        val selected = if (directoriesOnly) 1 else options.indexOfFirst { it.id == sourceId }.let { if (it < 0) 0 else it + 2 }
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tv_playlists)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                if (!ownsLibrary(target)) return@setSingleChoiceItems
                sourceId = options.getOrNull(index - 2)?.id
                directoriesOnly = index == 1
                group = ""
                render()
            }.setNegativeButton(R.string.cancel, null).showTracked()
    }

    private fun managePlaylists() {
        val target = profile
        val options = library.playlists
        val builder = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tv_manage_playlists)
            .setNegativeButton(R.string.cancel, null)
        if (options.isEmpty()) {
            builder.setMessage(R.string.tv_empty)
        } else {
            builder.setItems(options.map { it.name }.toTypedArray()) { _, index ->
                if (ownsLibrary(target)) playlistActions(options[index], target)
            }
        }
        builder.showTracked()
    }

    private fun playlistActions(playlist: TvPlaylist, target: String) {
        val context = requireContext()
        val actions = buildList {
            if (playlist.address != null) {
                add(R.string.tv_copy_playlist_url)
                add(R.string.tv_refresh)
            }
            if (!playlist.id.startsWith("directory:")) add(R.string.rename)
            add(R.string.tv_remove_playlist)
        }
        MaterialAlertDialogBuilder(context).setTitle(playlist.name).setItems(actions.map(::getString).toTypedArray()) { _, index ->
            if (!ownsLibrary(target)) return@setItems
            when (actions[index]) {
                R.string.tv_copy_playlist_url -> {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(playlist.name, requireNotNull(playlist.address)))
                    android.widget.Toast.makeText(context, R.string.tv_playlist_url_copied, android.widget.Toast.LENGTH_SHORT).show()
                }

                R.string.tv_refresh -> refreshPlaylist(playlist, target)

                R.string.rename -> renamePlaylist(playlist, target)

                R.string.tv_remove_playlist -> removePlaylist(playlist, target)
            }
        }.setNegativeButton(R.string.cancel, null).showTracked()
    }

    private fun refreshPlaylist(playlist: TvPlaylist, target: String) {
        if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(requireContext())) return
        val selection = TvDirectory.selection(requireContext(), playlist)
        runWork {
            val result = withContext(Dispatchers.IO) {
                if (selection != null) {
                    TvDirectory.load(selection)
                } else {
                    val loaded = TvPlaylistLoader.load(requireNotNull(playlist.address), playlist.name)
                    playlist.copy(address = loaded.first, channels = loaded.second.channels, updatedAt = System.currentTimeMillis()) to loaded.second.skipped
                }
            }
            persist(target) { current -> current.refreshExistingPlaylist(playlist, result.first) }
        }
    }

    private fun renamePlaylist(playlist: TvPlaylist, target: String) {
        val input = layoutInflater.inflate(R.layout.dialog_radio_input, null) as TextInputLayout
        input.hint = getString(R.string.tv_playlist_name)
        input.editText?.setText(playlist.name)
        input.editText?.filters = arrayOf(android.text.InputFilter.LengthFilter(128))
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.rename).setView(input)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.save, null).showTracked()
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!ownsLibrary(target)) {
                dialog.dismiss()
                return@setOnClickListener
            }
            val name = input.editText?.text.toString().trim()
            if (name.isBlank()) {
                input.error = getString(R.string.tv_playlist_name)
                return@setOnClickListener
            }
            if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(requireContext())) return@setOnClickListener
            dialog.dismiss()
            runWork { persist(target) { current -> current.renameCustomPlaylist(playlist.id, name) } }
        }
    }

    private fun removePlaylist(playlist: TvPlaylist, target: String) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tv_remove_playlist).setMessage(R.string.tv_remove_confirm)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.delete) { _, _ ->
                if (!ownsLibrary(target)) return@setPositiveButton
                if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(requireContext())) return@setPositiveButton
                runWork { persist(target) { current -> current.removePlaylist(playlist.id) } }
            }.showTracked()
    }

    private fun channelActions(channel: TvChannel) {
        if (work?.isActive == true || !libraryReady) return
        val target = profile
        val saved = channel.urls.any(library.favorites::contains)
        val options = mutableListOf(getString(if (saved) R.string.tv_remove_favorite else R.string.tv_save_favorite))
        if (channel.alternatives.isNotEmpty()) options.add(getString(R.string.tv_choose_stream))
        val shortcutIndex = options.size
        options.add(getString(R.string.launcher_shortcut_add))
        val bulkSaveIndex = options.size
        options.add(getString(R.string.station_bulk_save))
        val bulkUnsaveIndex = options.size
        options.add(getString(R.string.station_bulk_unsave))
        MaterialAlertDialogBuilder(requireContext()).setTitle(channel.name)
            .setItems(options.toTypedArray()) { _, which ->
                if (ProfileManager.getActiveProfileId(requireContext()) != target) return@setItems
                if (which == bulkSaveIndex || which == bulkUnsaveIndex) {
                    showBulkChannels(channel, which == bulkSaveIndex, target)
                } else if (which == shortcutIndex) {
                    org.schabi.newpipe.shortcuts.LauncherShortcuts.request(
                        this,
                        org.schabi.newpipe.shortcuts.LauncherShortcutTarget.tv(channel),
                        target
                    )
                } else if (which == 1) {
                    chooseStream(channel)
                } else {
                    runWork {
                        persist(target) { current ->
                            current.copy(favorites = if (saved) current.favorites - channel.urls.toSet() else current.favorites + channel.urls)
                        }
                    }
                }
            }.setNegativeButton(R.string.cancel, null).showTracked()
    }

    private fun showBulkChannels(first: TvChannel, save: Boolean, target: String) {
        if (!ownsLibrary(target) || work?.isActive == true) return
        val visible = channels?.currentList?.distinctBy { it.url }.orEmpty()
        if (visible.isEmpty()) return
        val dialog = org.schabi.newpipe.local.stations.StationBulkSelectionDialog.create(
            requireContext(),
            visible.map { it.name }.toTypedArray(),
            visible.indexOfFirst { it.url == first.url },
            save
        ) { selection ->
            if (!ownsLibrary(target) || work?.isActive == true) return@create
            if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(requireContext())) return@create
            val currentUrls = channels?.currentList.orEmpty().mapTo(hashSetOf()) { it.url }
            val chosen = visible.filterIndexed { index, item -> selection[index] && item.url in currentUrls }
            if (chosen.isNotEmpty()) runWork { persist(target) { current -> current.withFavoriteChannels(chosen, save) } }
        }
        dialog.show()
        trackDialog(dialog)
    }

    private fun chooseStream(channel: TvChannel) {
        val labels = channel.urls.mapIndexed { index, url -> getString(R.string.tv_stream_choice, index + 1, url.toHttpUrlOrNull()?.host.orEmpty()) }
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.tv_choose_stream).setItems(labels.toTypedArray()) { _, which ->
            play(channel, channel.urls[which])
        }.setNegativeButton(R.string.cancel, null).showTracked()
    }

    private fun trackDialog(dialog: androidx.appcompat.app.AlertDialog) {
        dialogs.add(dialog)
        dialog.setOnDismissListener { dialogs.remove(dialog) }
    }

    private fun MaterialAlertDialogBuilder.showTracked(): androidx.appcompat.app.AlertDialog = show().also(::trackDialog)

    private fun play(channel: TvChannel, stream: String = channel.url) {
        if (ProfileManager.getActiveProfileId(requireContext()) != profile) return
        val visible = channels?.currentList ?: return
        val queue = TvPlaybackQueue.create(visible, channel, stream, profile) ?: return
        NavigationHelper.playOnMainPlayer(requireContext(), queue, false)
    }
}
