package com.pwc.officepresence.ui.compose

/**
 * How In and Out look on Today. Ids match AppPrefs.todayStyle.
 * Building badge is the default. The choice is stored on this phone.
 */
enum class TodayStyle(val id: String, val label: String) {
    SideBar("side_bar", "Side bar"),
    StatusPill("status_pill", "Status pill"),
    Underline("underline", "Underline"),
    BuildingBadge("building_badge", "Building badge"),
    StatusCard("status_card", "Status card"),
    LiveLabel("live_label", "Live label"),
    Stamp("stamp", "Stamp"),
    Sentence("sentence", "Sentence"),
    ;

    val isDefault: Boolean get() = this == BuildingBadge

    companion object {
        fun fromId(id: String?): TodayStyle =
            entries.firstOrNull { it.id == id } ?: BuildingBadge
    }
}
