package org.photocleaner.app

import org.json.JSONObject

/**
 * Reads the published manifest and hands the values to [UpdateLogic.decide].
 *
 * This is the only part of the update check that needs a JSON parser, and the parser is Android's,
 * so it is kept out of the pure-Kotlin logic that the JVM tests run.
 */
object UpdateManifest {

    fun parse(body: String, installedCode: Int): UpdateLogic.Result {
        if (body.isBlank()) return UpdateLogic.Result.Failed("empty response")
        if (body.length > UpdateLogic.MAX_BYTES) return UpdateLogic.Result.Failed("manifest too large")
        val root = try { JSONObject(body) } catch (e: Exception) {
            return UpdateLogic.Result.Failed("not JSON")
        }
        // The published manifest nests the apps under "apps"; a flat manifest is accepted too.
        val entry = root.optJSONObject("apps")?.optJSONObject(UpdateLogic.APP_KEY)
            ?: root.optJSONObject(UpdateLogic.APP_KEY)
            ?: return UpdateLogic.Result.Failed("no entry for this app")
        return UpdateLogic.decide(
            code = entry.optInt("versionCode", 0),
            version = entry.optString("version", ""),
            url = entry.optString("url", ""),
            installedCode = installedCode
        )
    }
}
