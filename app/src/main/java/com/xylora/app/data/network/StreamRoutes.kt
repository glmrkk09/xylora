package com.xylora.app.data.network

import java.util.Collections

/**
 * Remembers how each stream URL was minted: through which proxy, and with which headers.
 * googlevideo ties a URL to the IP and client that asked for it, so the media fetch has to
 * repeat both, even if the rotator has moved on since.
 */
object StreamRoutes {
    /** [proxy] is null when the URL was minted on the direct connection. */
    class Route(val proxy: ProxySpec?, val headers: Map<String, String>)

    private const val MAX = 256

    private val routes: MutableMap<String, Route> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Route>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Route>?) = size > MAX
        }
    )

    fun pin(url: String, proxy: ProxySpec?, headers: Map<String, String>) {
        if (url.isNotBlank()) routes[url] = Route(proxy, headers)
    }

    fun of(url: String): Route? = routes[url]
}
