package com.xylora.app.data.network

import com.xylora.app.AppLog

/** Remembers the latest extraction failure so the UI can show it. */
object LastError {
    @Volatile
    var message: String = ""
        private set

    fun note(e: Throwable) {
        AppLog.error("Extractor", "Extraction failed", e)
        message = "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(200)
    }
}
