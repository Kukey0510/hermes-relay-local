package com.hermesandroid.relay.ui.screens

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun materialLibraryUrl(baseUrl: String): String? {
    val base = baseUrl.toHttpUrlOrNull() ?: return null
    return base.newBuilder()
        .encodedPath("${base.encodedPath.trimEnd('/')}/api/material")
        .username("")
        .password("")
        .query(null)
        .fragment(null)
        .build()
        .toString()
}
