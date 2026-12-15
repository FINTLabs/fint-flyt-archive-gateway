package no.novari.flyt.archive.gateway.links

import no.novari.fint.model.resource.FintLinks
import no.novari.fint.model.resource.Link
import java.util.function.Supplier

object ResourceLinkUtil {
    @JvmStatic
    fun getFirstSelfLink(resource: FintLinks): String =
        getSelfLinks(resource).firstOrNull() ?: throw NoSuchLinkException.noSelfLink(resource)

    @JvmStatic
    fun getSelfLinks(resource: FintLinks): List<String> = hrefs(resource.selfLinks)

    @JvmStatic
    fun getFirstLink(
        linkProducer: Supplier<List<Link>?>,
        resource: FintLinks,
        linkedResourceName: String,
    ): String =
        hrefs(linkProducer.get()).firstOrNull()
            ?: throw NoSuchLinkException.noLink(resource, linkedResourceName)

    /**
     * Every link read goes through here. The FINT model accepts what Jackson gives it: a missing relation is `null`,
     * not an empty list, and `[null]`, `[{}]` and `[{"href":""}]` are accepted too. None of those is a usable link.
     */
    private fun hrefs(links: List<Link?>?): List<String> =
        links.orEmpty().mapNotNull { link -> link?.href?.takeIf(String::isNotBlank) }
}
