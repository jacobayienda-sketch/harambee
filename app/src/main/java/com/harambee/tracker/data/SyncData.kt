package com.harambee.tracker.data

import kotlinx.serialization.Serializable

/** What travels between phones (via the sharing server). Photos, voice notes and review-pending payments stay on the phone. */
@Serializable
data class RemoteContribution(
    val remoteId: String,
    val mpesaCode: String? = null,
    val amountCents: Long,
    val senderName: String,
    val senderPhone: String? = null,
    val listName: String? = null,
    val contributorKey: String,
    val receivedAt: Long,
    val source: String,
    val status: String,
    val note: String = "",
    val anonymous: Boolean = false,
    val countedAt: Long? = null,
    val updatedAt: Long,
    val addedBy: String? = null,
)

@Serializable
data class RemoteExpense(
    val remoteId: String,
    val kind: String,
    val category: String = "",
    val description: String = "",
    val amountCents: Long,
    val paidAt: Long,
    val paidTo: String = "",
    val mpesaCode: String? = null,
    val updatedAt: Long,
    val addedBy: String? = null,
)

@Serializable
data class RemoteDeletion(val remoteId: String, val kind: String)

@Serializable
data class RemoteCampaignInfo(
    val name: String,
    val intro: String = "",
    val targetCents: Long? = null,
    val payToName: String = "",
    val payToNumber: String = "",
    val footer: String = "",
    val nameDisplay: String = "FULL",
    val showAmounts: Boolean = true,
    val kind: String = CampaignKind.HARAMBEE,
    val duesPeriod: String? = null,
    val expectedCents: Long? = null,
    val template: String? = null,
    val startAt: Long = 0,
)

@Serializable
data class SyncRequest(
    val cursor: Long,
    val device: String,
    /** Only the organiser (admin key) sends Harambee details; others receive them. */
    val campaign: RemoteCampaignInfo? = null,
    val contributions: List<RemoteContribution> = emptyList(),
    val expenses: List<RemoteExpense> = emptyList(),
    val deletions: List<RemoteDeletion> = emptyList(),
    /** The privacy-filtered public page, already rendered on the phone. */
    val publicHtml: String? = null,
)

@Serializable
data class SyncResponse(
    val cursor: Long,
    val contributions: List<RemoteContribution> = emptyList(),
    val expenses: List<RemoteExpense> = emptyList(),
    val deletions: List<RemoteDeletion> = emptyList(),
    val campaign: RemoteCampaignInfo? = null,
)

@Serializable
data class CreateSharedResponse(val id: String, val adminKey: String, val teamKey: String, val publicId: String)

@Serializable
data class JoinResponse(val id: String, val publicId: String, val campaign: RemoteCampaignInfo)

fun Campaign.toRemoteInfo() = RemoteCampaignInfo(
    name, intro, targetCents, payToName, payToNumber, footer, nameDisplay, showAmounts, kind, duesPeriod, expectedCents, template, startAt,
)

/** Organiser keys start with "a_", team keys with "t_". */
val Campaign.isShareOwner: Boolean get() = shareKey?.startsWith("a_") == true
