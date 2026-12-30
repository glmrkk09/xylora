package com.xylora.app.engine

import dalvik.system.DexClassLoader

class EngineClassLoader(path: String, parent: ClassLoader) : DexClassLoader(path, null, null, parent) {

    private val ownFirst = listOf(
        "com.xylora.app.data.network.LocalExtractorSource",
        "org.schabi.newpipe.",
        "org.jsoup.",
        "org.mozilla.",
        "com.grack.nanojson.",
        "com.google.protobuf."
    )

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (ownFirst.any { name.startsWith(it) }) {
            findLoadedClass(name)?.let { return it }
            try {
                return findClass(name)
            } catch (_: ClassNotFoundException) {
            }
        }
        return super.loadClass(name, resolve)
    }
}
