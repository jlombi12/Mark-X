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

        fun enabledPagerPages(
            kitchenEnabled: Boolean,
            healthEnabled: Boolean,
            deskEnabled: Boolean
        ): List<MarkWorkspacePage> = buildList {
            if (kitchenEnabled) add(KITCHEN)
            add(TODAY)
            if (healthEnabled) add(HEALTH)
            if (deskEnabled) add(THE_DESK)
        }
    }
}

/**
 * Primary 3-tab Liquid Glass bottom navigation bar destinations.
 */
enum class MarkBottomTab(
    val index: Int,
    val stateKey: String,
    val label: String
) {
    TODAY(index = 0, stateKey = "TODAY", label = "Today"),
    ASK_MARK(index = 1, stateKey = "ASK_MARK", label = "Ask Mark"),
    LIBRARY(index = 2, stateKey = "LIBRARY", label = "Library");

    companion object {
        val tabs: List<MarkBottomTab> = listOf(TODAY, ASK_MARK, LIBRARY)

        fun fromIndex(index: Int): MarkBottomTab =
            tabs.firstOrNull { it.index == index } ?: TODAY
    }
}

/**
 * Optional add-on packs surfaced inside Library (never cluttering the 3-tab bottom bar).
 * All three default to OFF in Settings.
 */
enum class LibraryAddOnPack(
    val page: MarkWorkspacePage,
    val title: String,
    val subtitle: String
) {
    KITCHEN(
        page = MarkWorkspacePage.KITCHEN,
        title = "Kitchen & Groceries",
        subtitle = "Pantry, grocery lists, and meal plans"
    ),
    WELLNESS(
        page = MarkWorkspacePage.HEALTH,
        title = "Wellness & Breathing",
        subtitle = "Daily check-ins, habits, and calm breathing"
    ),
    RESEARCH(
        page = MarkWorkspacePage.THE_DESK,
        title = "Research Desk",
        subtitle = "Reading briefs, saved topics, and research notes"
    );

    companion object {
        fun enabledPacks(
            kitchenEnabled: Boolean,
            healthEnabled: Boolean,
            deskEnabled: Boolean
        ): List<LibraryAddOnPack> = buildList {
            if (kitchenEnabled) add(KITCHEN)
            if (healthEnabled) add(WELLNESS)
            if (deskEnabled) add(RESEARCH)
        }
    }
}
