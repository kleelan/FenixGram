/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController.formatString
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deletes all messages authored by the current user in any chat (private, group, supergroup, topic, or channel).
 */
object FenixMessageCleanupHelper {

    private const val PAGE_LIMIT = 100
    private const val DELETE_BATCH_SIZE = 100
    private const val DELETE_PACE_MS = 250L

    @JvmStatic
    fun confirmAndDeleteMyMessages(chatActivity: ChatActivity) {
        val activity = chatActivity.parentActivity ?: return
        val resourcesProvider = chatActivity.resourceProvider

        val confirmDialog = AlertDialog.Builder(activity, resourcesProvider)
            .setTitle(getString(R.string.FenixDeleteMyMessages))
            .setMessage(getString(R.string.FenixDeleteMyMessagesConfirm))
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                startDeleteFlow(chatActivity)
            }
            .create()
        chatActivity.showDialog(confirmDialog)
        confirmDialog.redPositive()
    }

    private fun startDeleteFlow(chatActivity: ChatActivity) {
        val activity = chatActivity.parentActivity ?: return
        val account = chatActivity.currentAccount
        val dialogId = chatActivity.dialogId
        val topicId = chatActivity.threadId
        val currentChat = chatActivity.currentChat
        val encryptedChat = chatActivity.currentEncryptedChat
        val selfId = UserConfig.getInstance(account).clientUserId
        val messagesController = MessagesController.getInstance(account)
        val connectionsManager = ConnectionsManager.getInstance(account)
        val peer = messagesController.getInputPeer(dialogId) ?: return

        val cancelled = AtomicBoolean(false)
        val progressDialog = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER, chatActivity.resourceProvider).apply {
            setMessage(getString(R.string.FenixDeletingMessages))
            setCanceledOnTouchOutside(false)
            setOnCancelListener { cancelled.set(true) }
        }
        chatActivity.showDialog(progressDialog)

        var collectedIds = IntArray(256)
        var collectedSize = 0
        fun addCollectedId(id: Int) {
            if (collectedSize == collectedIds.size) {
                collectedIds = collectedIds.copyOf(collectedIds.size * 2)
            }
            collectedIds[collectedSize++] = id
        }
        val isBroadcastChannel = currentChat != null && ChatObject.isChannel(currentChat) && !currentChat.megagroup

        fun finishWithCount(deletedCount: Int) {
            AndroidUtilities.runOnUIThread {
                if (progressDialog.isShowing) {
                    try {
                        progressDialog.dismiss()
                    } catch (_: Exception) {
                    }
                }
                if (chatActivity.parentActivity == null || chatActivity.parentActivity.isFinishing) return@runOnUIThread
                if (deletedCount <= 0) {
                    BulletinFactory.of(chatActivity).createSimpleBulletin(R.raw.info, getString(R.string.FenixNoOwnMessagesFound)).show()
                } else {
                    BulletinFactory.of(chatActivity).createSuccessBulletin(
                        formatString(R.string.FenixDeletedMessagesCount, deletedCount)
                    ).show()
                }
            }
        }

        fun dispatchBatchedDeletes() {
            if (cancelled.get() || collectedSize == 0) {
                finishWithCount(0)
                return
            }
            // Sort and deduplicate primitive ints in-place (0 boxed Integer allocations).
            java.util.Arrays.sort(collectedIds, 0, collectedSize)
            var uniqueCount = 0
            for (i in 0 until collectedSize) {
                val id = collectedIds[i]
                if (uniqueCount == 0 || collectedIds[uniqueCount - 1] != id) {
                    collectedIds[uniqueCount++] = id
                }
            }
            val totalCount = uniqueCount
            val totalBatches = (totalCount + DELETE_BATCH_SIZE - 1) / DELETE_BATCH_SIZE

            fun sendBatch(batchIndex: Int) {
                if (cancelled.get()) {
                    finishWithCount(batchIndex * DELETE_BATCH_SIZE)
                    return
                }
                if (batchIndex >= totalBatches) {
                    finishWithCount(totalCount)
                    return
                }
                val start = batchIndex * DELETE_BATCH_SIZE
                val end = minOf(start + DELETE_BATCH_SIZE, totalCount)
                val batch = ArrayList<Int>(end - start)
                for (i in start until end) {
                    batch.add(collectedIds[i])
                }
                messagesController.deleteMessages(batch, null, encryptedChat, dialogId, topicId.toInt(), true, 0)
                if (batchIndex + 1 < totalBatches) {
                    AndroidUtilities.runOnUIThread({ sendBatch(batchIndex + 1) }, DELETE_PACE_MS)
                } else {
                    finishWithCount(totalCount)
                }
            }
            AndroidUtilities.runOnUIThread { sendBatch(0) }
        }

        fun fetchChannelHistoryFallback(offsetId: Int) {
            if (cancelled.get()) {
                finishWithCount(0)
                return
            }
            val req = TLRPC.TL_messages_getHistory().apply {
                this.peer = peer
                this.offset_id = offsetId
                this.limit = PAGE_LIMIT
            }
            connectionsManager.sendRequest(req) { response, error ->
                if (cancelled.get() || error != null || response !is TLRPC.messages_Messages) {
                    dispatchBatchedDeletes()
                    return@sendRequest
                }
                val msgs = response.messages
                if (msgs.isEmpty()) {
                    dispatchBatchedDeletes()
                    return@sendRequest
                }
                var minId = offsetId
                for (msg in msgs) {
                    if (msg == null) continue
                    if (minId == 0 || msg.id < minId) {
                        minId = msg.id
                    }
                    val isOwn = msg.out || (msg.from_id is TLRPC.TL_peerUser && msg.from_id.user_id == selfId)
                    if (isOwn && msg !is TLRPC.TL_messageService && msg.id > 0) {
                        addCollectedId(msg.id)
                    }
                }
                if (msgs.size < PAGE_LIMIT || minId <= 1 || minId == offsetId) {
                    dispatchBatchedDeletes()
                } else {
                    fetchChannelHistoryFallback(minId)
                }
            }
        }

        fun fetchOwnSearchPage(offsetId: Int) {
            if (cancelled.get()) {
                finishWithCount(0)
                return
            }
            val req = TLRPC.TL_messages_search().apply {
                this.peer = peer
                this.q = ""
                this.from_id = TLRPC.TL_inputPeerSelf()
                this.saved_reaction = null
                this.filter = TLRPC.TL_inputMessagesFilterEmpty()
                if (topicId != 0L) {
                    this.top_msg_id = topicId.toInt()
                    this.flags = this.flags or 2
                }
                this.offset_id = offsetId
                this.limit = PAGE_LIMIT
            }
            connectionsManager.sendRequest(req) { response, error ->
                if (cancelled.get()) {
                    finishWithCount(0)
                    return@sendRequest
                }
                if (error != null || response !is TLRPC.messages_Messages) {
                    if (isBroadcastChannel && collectedSize == 0 && (currentChat.creator || ChatObject.canUserDoAction(currentChat, ChatObject.ACTION_DELETE_MESSAGES))) {
                        fetchChannelHistoryFallback(0)
                    } else {
                        dispatchBatchedDeletes()
                    }
                    return@sendRequest
                }
                val msgs = response.messages
                if (msgs.isEmpty()) {
                    if (isBroadcastChannel && collectedSize == 0 && (currentChat.creator || ChatObject.canUserDoAction(currentChat, ChatObject.ACTION_DELETE_MESSAGES))) {
                        fetchChannelHistoryFallback(0)
                    } else {
                        dispatchBatchedDeletes()
                    }
                    return@sendRequest
                }
                var minId = offsetId
                for (msg in msgs) {
                    if (msg == null) continue
                    if (minId == 0 || msg.id < minId) {
                        minId = msg.id
                    }
                    if (msg !is TLRPC.TL_messageService && msg.id > 0) {
                        addCollectedId(msg.id)
                    }
                }
                if (msgs.size < PAGE_LIMIT || minId <= 1 || minId == offsetId) {
                    dispatchBatchedDeletes()
                } else {
                    fetchOwnSearchPage(minId)
                }
            }
        }

        if (encryptedChat != null) {
            fetchChannelHistoryFallback(0)
        } else {
            fetchOwnSearchPage(0)
        }
    }
}
