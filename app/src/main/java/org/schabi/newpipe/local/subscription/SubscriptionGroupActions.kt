package org.schabi.newpipe.local.subscription

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.local.subscription.dialog.FeedGroupDialog
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.profiles.ProfileRecord

internal class SubscriptionGroupActions(
    private val fragment: Fragment,
    private val manager: SubscriptionManager
) {
    private val context = fragment.requireContext().applicationContext
    private val sourceProfileId = ProfileManager.getActiveProfileId(context)
    private val disposables = CompositeDisposable()
    private var dialog: AlertDialog? = null
    private var generation = 0
    private var busy = false

    fun show(groupId: Long, name: String) {
        if (FeedGroupEntity.isVirtualGroup(groupId) || busy || !canInteract()) return
        close()
        if (KidsMode.requiresParentAccess(context)) {
            edit(groupId)
            return
        }
        val profiles = ProfileManager.getProfiles(context)
        val others = profiles.filter { it.id != sourceProfileId }
        val actions = buildList {
            add(Action.EDIT)
            if (others.isNotEmpty()) add(Action.COPY)
            add(Action.REMOVE)
            if (others.isNotEmpty()) add(Action.MOVE)
        }
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(name)
            .setItems(actions.map { fragment.getString(it.title) }.toTypedArray()) { _, which ->
                when (val action = actions[which]) {
                    Action.EDIT -> edit(groupId)
                    Action.REMOVE -> selectProfile(action, groupId, name, profiles)
                    else -> selectProfile(action, groupId, name, others)
                }
            }
            .show()
    }

    private fun selectProfile(action: Action, groupId: Long, name: String, profiles: List<ProfileRecord>) {
        if (!canTransfer()) return
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(action.title)
            .setItems(profiles.map { ProfileManager.getDisplayName(context, it) }.toTypedArray()) { _, selected ->
                val profile = profiles[selected]
                val label = ProfileManager.getDisplayName(context, profile)
                if (action == Action.COPY) {
                    run({
                        check(
                            ProfileManager.getActiveProfileId(context) == sourceProfileId &&
                                !KidsMode.requiresParentAccess(context) &&
                                ProfileManager.getProfile(context, profile.id) != null
                        )
                        manager.copyGroupToProfile(groupId, profile.id)
                    }) {
                        toast(fragment.getString(R.string.group_subscribed_to_profile, name, label))
                    }
                } else {
                    run({ manager.previewGroupTransfer(groupId, profile.id, action == Action.MOVE) }) { plan ->
                        confirm(action, plan, label)
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirm(action: Action, plan: GroupProfileTransfer.Plan, label: String) {
        val retained = plan.memberIds.size - plan.exclusiveIds.size
        val message = if (plan.move) {
            val source = ProfileManager.getProfile(context, sourceProfileId) ?: return
            fragment.getString(
                R.string.group_move_to_profile_confirm,
                plan.source.name,
                ProfileManager.getDisplayName(context, source),
                label,
                plan.newSubscriptionIds.size,
                plan.exclusiveIds.size,
                retained
            )
        } else {
            fragment.getString(
                R.string.group_unsubscribe_from_profile_confirm,
                plan.removedGroup.name,
                label,
                plan.exclusiveIds.size,
                retained
            )
        }
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(action.title)
            .setMessage(listOfNotNull(message, plan.playlistConfirmation(context)).joinToString("\n\n"))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(action.title) { _, _ ->
                run({
                    manager.applyGroupTransfer(plan)
                    true
                }) {
                    toast(fragment.getString(R.string.group_profile_transfer_complete))
                }
            }
            .show()
    }

    private fun <T : Any> run(work: () -> T, success: (T) -> Unit) {
        if (busy || !canTransfer()) return
        val request = generation
        val view = fragment.requireView()
        busy = true
        disposables.add(
            Single.fromCallable(work)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ result ->
                    if (request != generation) return@subscribe
                    busy = false
                    if (fragment.view === view && canTransfer()) success(result)
                }, { error ->
                    if (request != generation) return@subscribe
                    busy = false
                    if (fragment.view === view && canInteract()) showError(error)
                })
        )
    }

    private fun canInteract(): Boolean = fragment.view != null &&
        ProfileManager.getActiveProfileId(context) == sourceProfileId &&
        !fragment.parentFragmentManager.isStateSaved

    private fun canTransfer(): Boolean = canInteract() && !KidsMode.requiresParentAccess(context)

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun showError(error: Throwable) {
        if (error is GroupProfileTransfer.Rejected) {
            dialog = MaterialAlertDialogBuilder(fragment.requireContext())
                .setMessage(error.message)
                .setPositiveButton(R.string.ok, null)
                .show()
        } else {
            ErrorUtil.showSnackbar(fragment, ErrorInfo(error, UserAction.SUBSCRIPTION_CHANGE, "Transferring channel group"))
        }
    }

    private fun edit(groupId: Long) {
        if (canInteract()) FeedGroupDialog.newInstance(groupId).show(fragment.parentFragmentManager, null)
    }

    fun close() {
        generation++
        dialog?.dismiss()
        dialog = null
        disposables.clear()
        busy = false
    }

    private enum class Action(val title: Int) {
        EDIT(R.string.feed_group_dialog_edit_title),
        COPY(R.string.group_subscribe_to_profile),
        REMOVE(R.string.group_unsubscribe_from_profile),
        MOVE(R.string.group_move_to_profile)
    }
}
