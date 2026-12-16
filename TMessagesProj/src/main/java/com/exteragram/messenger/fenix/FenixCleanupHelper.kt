/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

/**
 * Shared dialog cleanup actions (Read All across all folders, mentions, reactions, and unread marks).
 */
object FenixCleanupHelper {

    @JvmStatic
    fun readAllDialogs(account: Int, fragment: BaseFragment?) {
        val storage = MessagesStorage.getInstance(account)
        val controller = MessagesController.getInstance(account)

        storage.readAllDialogs(-1)

        val dialogs = ArrayList(controller.allDialogs)
        for (dialog in dialogs) {
            if (dialog == null) continue
            if (dialog.unread_mark) {
                controller.markDialogAsRead(
                    dialog.id,
                    dialog.top_message,
                    Math.min(0, dialog.top_message),
                    dialog.last_message_date,
                    false,
                    0,
                    Math.max(0, dialog.unread_count),
                    true,
                    0
                )
            }
            if (dialog.unread_mentions_count > 0) {
                controller.markMentionsAsRead(dialog.id, 0)
            }
            if (dialog.unread_reactions_count > 0) {
                controller.markReactionsAsRead(dialog.id, 0)
            }
        }

        if (fragment != null && fragment.parentActivity != null) {
            BulletinFactory.of(fragment).createSuccessBulletin(getString(R.string.FenixAllChatsRead)).show()
        }
    }
}
