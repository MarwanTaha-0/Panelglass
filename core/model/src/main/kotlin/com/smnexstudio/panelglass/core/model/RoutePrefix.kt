package com.smnexstudio.panelglass.core.model

/**
 * The addressing segment some routes put in front of every model id in their own list.
 *
 * Nothing here names a segment, and nothing here is per provider: the segment is learned from the list the server just
 * returned, kept per route, and added back only by an endpoint template that carries it. A route whose list mixes
 * segments teaches nothing, and an id that carries no segment is left exactly as it came.
 */
object RoutePrefix {

    /**
     * The segment every id in [ids] shares, up to and including the first "/", or null when the list teaches nothing.
     *
     * Nothing is learned from a list that is empty, from a list where any id has no "/" in it, or from one where two ids
     * disagree - a mixed list is evidence about no single shape. A segment that would leave an id empty is not a prefix:
     * an id that is exactly the segment is not addressed by it.
     */
    fun learned(ids: List<String>): String? {
        if (ids.isEmpty()) return null
        val cut = ids.first().indexOf(SEPARATOR)
        if (cut <= 0) return null
        val segment = ids.first().substring(0, cut + 1)
        return if (ids.all { it.startsWith(segment) && it.length > segment.length }) segment else null
    }

    /**
     * [id] without the route's learned [prefix]: the form the app stores and sends.
     *
     * The segment is removed once, never in a loop, so an id that happens to carry it twice keeps its second one - the
     * interior of an id is never edited. An id that would become empty is left as it is.
     */
    fun base(id: String, prefix: String?): String =
        if (prefix != null && id.length > prefix.length && id.startsWith(prefix)) id.removePrefix(prefix) else id

    /**
     * [id] as a list of that route shows it: the learned segment hidden, because it is the server's addressing and not
     * part of the name. With no shape known nothing is hidden, so what he typed is what he reads.
     */
    fun shown(id: String, prefix: String?): String = base(id, prefix)

    /**
     * The segment an endpoint template addresses its models with, or null when the template carries none.
     *
     * The template says where the id goes; whatever whole segment sits directly in front of that place is the route's
     * own addressing, and it is taken from the template rather than named anywhere.
     */
    fun fromTemplate(template: String): String? {
        val at = template.indexOf(PLACEHOLDER)
        if (at <= 0) return null
        val before = template.substring(0, at)
        if (!before.endsWith(SEPARATOR)) return null
        val cut = before.dropLast(1).lastIndexOf(SEPARATOR)
        return before.substring(cut + 1)
    }

    /**
     * [id] as the wire must carry it on a route whose path template is [routeTemplate]: the learned [prefix] is removed
     * only when that template puts exactly it back, so what is sent is always what the provider listed.
     *
     * A list that happens to share a first segment does not prove the segment is addressing: one item, or one
     * publisher's ids, look exactly like a prefixed list. Only the route's own template can prove it, so a route with
     * no template - every compatible address - keeps the id exactly as the provider returned it or as he typed it.
     */
    fun wireBase(id: String, prefix: String?, routeTemplate: String?): String {
        val fromRoute = routeTemplate?.let { fromTemplate(it) } ?: return id
        return if (prefix != null && prefix == fromRoute) base(id, prefix) else id
    }

    /** The template's own segment put back in front of [id], and never doubled. */
    fun addressed(id: String, template: String): String {
        val segment = fromTemplate(template) ?: return id
        return if (id.startsWith(segment)) id else segment + id
    }

    private const val SEPARATOR = '/'
    private const val PLACEHOLDER = "{model}"
}
