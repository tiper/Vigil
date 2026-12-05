package io.github.tiper.vigil.data.onvif

import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.xmlStreaming

/**
 * A minimal, namespace-agnostic DOM. ONVIF devices disagree on prefixes, so lookups match on
 * local names only.
 */
internal class XmlElement(
    val name: String,
    val attributes: Map<String, String>,
    val children: List<XmlElement>,
    val text: String,
    /** The namespace the element is in, only needed to write it back with [toXml]. */
    val namespace: String = "",
) {
    fun child(name: String): XmlElement? = children.firstOrNull { it.name == name }

    fun children(name: String): List<XmlElement> = children.filter { it.name == name }

    /** First element named [name] anywhere below this one, depth-first. */
    fun find(name: String): XmlElement? {
        for (child in children) {
            if (child.name == name) return child
            child.find(name)?.let { return it }
        }
        return null
    }

    fun findAll(name: String): List<XmlElement> =
        children.flatMap { child -> (if (child.name == name) listOf(child) else emptyList()) + child.findAll(name) }

    /** Follows a path of local names, e.g. `path("Capabilities", "Media", "XAddr")`. */
    fun path(vararg names: String): XmlElement? = names.fold(this as XmlElement?) { element, name -> element?.child(name) }

    /**
     * This element as XML again, for sending back what a device said to send back. Attributes
     * lose their namespace, which lookups by local name never kept.
     *
     * @param extraAttributes more attributes for this element, as XML.
     */
    fun toXml(extraAttributes: String = "", inNamespace: String? = null): String {
        val declaration = if (namespace == inNamespace) "" else """ xmlns="${namespace.xmlEscaped()}""""
        val attributes = attributes.entries.joinToString("") { (name, value) -> """ $name="${value.xmlEscaped()}"""" }
        val content = text.xmlEscaped() + children.joinToString("") { it.toXml(inNamespace = namespace) }
        val start = "<$name$declaration$attributes$extraAttributes"
        return if (content.isEmpty()) "$start/>" else "$start>$content</$name>"
    }

    companion object {
        fun parse(xml: String): XmlElement {
            val reader = xmlStreaming.newReader(xml)
            val stack = ArrayDeque<Builder>()
            var root: XmlElement? = null
            while (reader.hasNext()) {
                when (reader.next()) {
                    EventType.START_ELEMENT -> stack.addLast(
                        Builder(
                            name = reader.localName,
                            namespace = reader.namespaceURI,
                            attributes = (0 until reader.attributeCount).associate {
                                reader.getAttributeLocalName(it) to reader.getAttributeValue(it)
                            },
                        ),
                    )
                    EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF ->
                        stack.lastOrNull()?.text?.append(reader.text)
                    EventType.END_ELEMENT -> {
                        val element = stack.removeLast().build()
                        stack.lastOrNull()?.children?.add(element) ?: run { root = element }
                    }
                    else -> Unit
                }
            }
            return checkNotNull(root) { "Empty XML document" }
        }
    }

    private class Builder(val name: String, val namespace: String, val attributes: Map<String, String>) {
        val children = mutableListOf<XmlElement>()
        val text = StringBuilder()

        fun build() = XmlElement(name, attributes, children, text.toString().trim(), namespace)
    }
}
