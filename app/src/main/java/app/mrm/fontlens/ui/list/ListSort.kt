package app.mrm.fontlens.ui.list

import app.mrm.fontlens.data.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory sort choice shared by the Library and Favorites screens. */
object ListSort {
    val order = MutableStateFlow(SortOrder.NAME_ASC)

    /** Last chosen direction; remembered while "Folder" is selected (folders have a single order). */
    var ascending = true
        private set

    fun select(field: Field, ascending: Boolean?) {
        if (ascending != null) this.ascending = ascending
        val asc = this.ascending
        order.value = when (field) {
            Field.NAME -> if (asc) SortOrder.NAME_ASC else SortOrder.NAME_DESC
            Field.DATE -> if (asc) SortOrder.DATE_ASC else SortOrder.DATE_DESC
            Field.FOLDER -> SortOrder.FOLDER
        }
    }

    fun fieldOf(o: SortOrder) = when (o) {
        SortOrder.NAME_ASC, SortOrder.NAME_DESC -> Field.NAME
        SortOrder.DATE_ASC, SortOrder.DATE_DESC -> Field.DATE
        SortOrder.FOLDER -> Field.FOLDER
    }

    enum class Field { NAME, DATE, FOLDER }
}
