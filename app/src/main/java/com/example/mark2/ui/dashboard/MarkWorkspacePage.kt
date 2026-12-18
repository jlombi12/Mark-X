package com.example.mark2.ui.dashboard

import com.example.mark2.domain.MarkStation

/**
 * Centralized user-facing workspace destination labels, strictly decoupled from underlying
 * agent personas (`Chief of Staff`, `Sous Chef`, `Coach`, `Odysseus`, `Librarian`).
 *
 * To rename `Library` to `Vault`, change [LIBRARY]'s `label` on a single line below.
 */
enum class MarkWorkspacePage(
    val stateKey: String,
    val label: String,
    val pagerIndex: Int?,
    val underlyingStation: MarkStation
) {
    KITCHEN(
        stateKey = "KITCHEN",
        label = "Kitchen",
        pagerIndex = 0,
        underlyingStation = MarkStation.SOUS_CHEF
    ),
    TODAY(
        stateKey = "TODAY",
        label = "Today",
        pagerIndex = 1,
        underlyingStation = MarkStation.MAIN
    ),
    HEALTH(
        stateKey = "HEALTH",
        label = "Health",
        pagerIndex = 2,
        underlyingStation = MarkStation.COACH
    ),
    THE_DESK(
        stateKey = "THE_DESK",
        label = "The Desk",
        pagerIndex = 3,
        underlyingStation = MarkStation.ODYSSEUS
    ),
    LIBRARY(
        stateKey = "LIBRARY",
        label = "Library", // Swap to "Vault" here in one line if desired
        pagerIndex = null,
        underlyingStation = MarkStation.ODYSSEUS
    );

    companion object {
        val pagerPages: List<MarkWorkspacePage> = listOf(KITCHEN, TODAY, HEALTH, THE_DESK)

        fun fromPagerIndex(index: Int): MarkWorkspacePage =
            pagerPages.firstOrNull { it.pagerIndex == index } ?: TODAY
    }
}
