package com.xylora.app.party

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLEncoder
import kotlinx.coroutines.flow.MutableStateFlow

data class PartyInvite(val server: String, val code: String, val by: String = "")

object PartyLink {
    const val DOWNLOAD_URL = "https://app.jxsyed-vfx.workers.dev/app/9a9b5e99"
    const val PACKAGE = "com.xylora.app"
    private val privateAddress =
        Regex("""(10\.\d{1,3}|192\.168|172\.(1[6-9]|2\d|3[01])|127\.\d{1,3})\.\d{1,3}\.\d{1,3}(:\d{1,5})?""")
    private val codePattern = Regex("[A-Z0-9]{6}")

    val pending = MutableStateFlow<PartyInvite?>(null)

    fun isLocal(hostAndPort: String): Boolean = privateAddress.matches(hostAndPort)

    private val tunnel = Regex("""https://[a-z0-9-]+\.trycloudflare\.com""")

    /** Links may only point at this Wi-Fi, a Cloudflare tunnel or the app's own party server. */
    fun invite(server: String?, code: String?, by: String? = null): PartyInvite? {
        val raw = server?.trimEnd('/') ?: return null
        val configured = com.xylora.app.BuildConfig.PARTY_SERVER.trimEnd('/')
        val address = when {
            isLocal(raw) -> "http://$raw"
            tunnel.matches(raw) || (configured.startsWith("https://") && raw == configured) -> raw
            else -> return null
        }
        val cleaned = code?.uppercase()?.takeIf(codePattern::matches) ?: return null
        return PartyInvite(address, cleaned, by.orEmpty().take(80))
    }

    fun webUrl(address: String, code: String) = "http://$address/j/$code"

    fun message(address: String, code: String) =
        "Listen with me on Xylora\n${webUrl(address, code)}\nParty code: $code\n" +
            "Join link works on my Wi-Fi or hotspot.\n\nNo app yet? Download it:\n$DOWNLOAD_URL"

    fun page(address: String, code: String?, by: String = ""): String {
        val open = code?.let {
            "intent://party?server=${encode(address)}&code=$it&by=${encode(by)}#Intent;scheme=xylora;package=$PACKAGE;" +
                "S.browser_fallback_url=${URLEncoder.encode(DOWNLOAD_URL, "UTF-8")};end"
        }
        val body = if (open == null) {
            "<h1>This party has ended</h1>"
        } else {
            "<h1>Join the party</h1><p class=\"code\">$code</p><a class=\"main\" href=\"$open\">Open in Xylora</a>"
        }
        val redirect = open?.let { "<script>location.replace(\"$it\")</script>" }.orEmpty()
        return "<!doctype html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Xylora party</title>" +
            "<style>body{background:#000;color:#fff;font-family:sans-serif;text-align:center;padding:48px 24px}" +
            "a{display:block;margin:16px auto;max-width:320px;padding:16px;border-radius:99px;" +
            "border:1px solid #555;color:#fff;text-decoration:none}a.main{background:#fff;color:#000}" +
            ".code{font-size:40px;letter-spacing:6px;font-weight:bold}</style></head><body>" +
            body + "<a href=\"$DOWNLOAD_URL\">Download Xylora</a>" + redirect + "</body></html>"
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun lanAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { face ->
                face.inetAddresses.toList()
                    .filter { it is Inet4Address && it.isSiteLocalAddress }
                    .mapNotNull { address -> rank(face.name)?.let { it to address.hostAddress } }
            }
            .minByOrNull { it.first }
            ?.second
    }.getOrNull()

    private fun rank(name: String): Int? = when {
        listOf("ap", "swlan", "softap").any(name::startsWith) -> 0
        name.startsWith("wlan") -> 1
        listOf("eth", "rndis", "usb", "bt-pan").any(name::startsWith) -> 2
        else -> null
    }
}
