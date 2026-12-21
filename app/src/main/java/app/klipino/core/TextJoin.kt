package app.klipino.core

/**
 * How several chosen items become one text when they are copied, shared or merged together.
 * The default leaves one empty line between two items and adds nothing else. [key] is what Settings stores.
 */
enum class JoinStyle(val key: String) {
    BLANK("blank"), LINE("newline"), BULLET("bullet"), DASH("dash"), NUMBER("number"), COMMA("comma"), SPACE("space");

    companion object {
        val keys = entries.map { it.key }
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: BLANK
    }
}

/** A single item is never changed: marks and numbers only make sense between several. */
fun joinItems(texts: List<String>, style: JoinStyle): String = if (texts.size < 2) texts.firstOrNull().orEmpty() else when (style) {
    JoinStyle.LINE -> texts.joinToString("\n")
    JoinStyle.BLANK -> texts.joinToString("\n\n")
    JoinStyle.BULLET -> texts.joinToString("\n") { "• $it" }
    JoinStyle.DASH -> texts.joinToString("\n") { "- $it" }
    JoinStyle.NUMBER -> texts.withIndex().joinToString("\n") { "${it.index + 1}. ${it.value}" }
    JoinStyle.COMMA -> texts.joinToString(", ")
    JoinStyle.SPACE -> texts.joinToString(" ")
}

/**
 * The chosen items among [items], in the order they were chosen: Copy, Share and Merge join their texts in this order.
 * [chosen] holds the ids in that order; an id chosen again after it was let go stands at its end.
 */
fun <T> inChosenOrder(items: List<T>, chosen: Collection<Long>, id: (T) -> Long): List<T> {
    val byId = items.associateBy(id)
    return chosen.mapNotNull { byId[it] }
}
