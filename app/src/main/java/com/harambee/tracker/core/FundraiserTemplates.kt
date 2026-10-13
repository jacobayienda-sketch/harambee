package com.harambee.tracker.core

/** Ready starting points for common Kenyan fundraisers: appeal text, closing line and expense categories. */
data class FundraiserTemplate(
    val id: String,
    val label: String,
    val emoji: String,
    val namePlaceholder: String,
    val intro: String,
    val footer: String,
    val expenseCategories: List<String>,
    /** Regular dues instead of a one-off Harambee. */
    val isDues: Boolean = false,
)

object FundraiserTemplates {
    val all = listOf(
        FundraiserTemplate(
            "BURIAL", "Burial", "🕊️", "e.g. Burial of Mzee Kiprotich",
            "Good morning colleagues. With deep sorrow we announce the passing of [name], [relationship] of our colleague [colleague]. " +
                "The family is raising funds for the funeral expenses and burial on [day]. Kindly send your generous contribution.",
            "Thanks for your generous contribution 🙏 May the family be comforted.",
            listOf("Mortuary", "Hospital bill", "Coffin", "Transport", "Tent & chairs", "Food", "Burial permit", "Other"),
        ),
        FundraiserTemplate(
            "MEDICAL", "Medical bill", "🏥", "e.g. Medical support for Grace",
            "Dear friends, [name] is admitted at [hospital] and the family needs support to clear the medical bill of KES [amount]. " +
                "Every contribution counts. Kindly send yours.",
            "Thank you for standing with the family 🙏 Get well soon, [name].",
            listOf("Hospital bill", "Medicine", "Tests & scans", "Transport", "Other"),
        ),
        FundraiserTemplate(
            "WEDDING", "Wedding", "💍", "e.g. Brian & Mercy's wedding",
            "Friends, we are pleased to invite your support for the wedding of [groom] and [bride] on [date]. " +
                "Kindly send your contribution to the committee.",
            "Asanteni sana for your love and support 🎉",
            listOf("Venue", "Catering", "Attire", "Decor", "Transport", "Photography", "Dowry", "Other"),
        ),
        FundraiserTemplate(
            "SCHOOL", "School fees", "🎓", "e.g. Fees for Kevin – Form 1",
            "Dear family and friends, we are raising school fees for [student] joining [school]. The total needed is KES [amount]. " +
                "Your support will make a difference.",
            "Thank you for investing in [student]'s future 🙏",
            listOf("Tuition fees", "Uniform", "Books", "Boarding items", "Transport", "Other"),
        ),
        FundraiserTemplate(
            "CHURCH", "Church project", "⛪", "e.g. Church roofing Harambee",
            "Beloved in Christ, we are raising funds for [project]. Our target is KES [amount]. Let us give generously as we build together.",
            "God bless you abundantly for your giving 🙏",
            listOf("Materials", "Labour", "Transport", "Fundi", "Other"),
        ),
        FundraiserTemplate(
            "DUES", "Welfare / chama dues", "🤝", "e.g. Sports dept welfare 2026",
            "Members, this is the record of our monthly contributions. Kindly keep your dues up to date.",
            "Thank you for keeping the group strong 💪",
            listOf("Bereavement support", "Get-well support", "Celebration", "Bank charges", "Other"),
            isDues = true,
        ),
        FundraiserTemplate("BLANK", "Start blank", "✏️", "e.g. Harambee name", "", "Thanks for your generous contribution 🙏", listOf("Other")),
    )

    fun byId(id: String?) = all.firstOrNull { it.id == id }
    val defaultCategories = listOf("Hospital bill", "Transport", "Food", "Other")
}

/** Money out of a Harambee, summarised for updates and reports. */
data class Spending(
    val spentCents: Long,
    val handedOverCents: Long,
    val chargesCents: Long,
    val byCategory: List<Pair<String, Long>>,
) {
    val totalOutCents: Long get() = spentCents + handedOverCents + chargesCents
    fun balance(receivedCents: Long) = receivedCents - totalOutCents

    /** Lines for WhatsApp updates and reports. */
    fun lines(receivedCents: Long): String = buildString {
        if (totalOutCents == 0L) return@buildString
        if (spentCents > 0) append("Spent: KES ").append(Money.format(spentCents)).append("\n")
        if (handedOverCents > 0) append("Handed to the family: KES ").append(Money.format(handedOverCents)).append("\n")
        if (chargesCents > 0) append("M-Pesa charges: KES ").append(Money.format(chargesCents)).append("\n")
        append("*Cash in hand: KES ").append(Money.format(balance(receivedCents))).append("*")
    }

    companion object {
        val NONE = Spending(0, 0, 0, emptyList())
    }
}
