package dev.nixup.manager.engine

import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * android.strict disables unlisted apps for the main user. AppSettings applies the same enabled=false setting as
 * android.apps and remembers its original value. Enabling an app by hand leaves the plan for the next build intact.
 * Older builds used pm hide. Keep their journal until each app has been brought back or migrated to disabled.
 */
class Strict(private val data: File, spec: JSONObject? = null, needed: Set<String> = emptySet()) {
    private val hiddenFile = File(data, "hidden")

    val keep: Set<String>? = spec?.let { it.strings("keep").toSet() + needed }

    /** All apps strict manages, including those already disabled. */
    var disabling: Set<String> = emptySet()
        private set

    /** Previously hidden apps to make available before installing updates. */
    var bringingBack: Set<String> = emptySet()
        private set

    private var migrating: Set<String> = emptySet()
    private var stale: List<String> = emptyList()

    /** Changes to the old hidden list. AppSettings reports changes to enabled states. */
    val changes: Boolean get() = bringingBack.isNotEmpty() || migrating.isNotEmpty() || stale.isNotEmpty()

    fun hidden(id: String): Device.Installed? = if (isHidden(id)) Device.installed(id, hidden = true) else null

    fun isHidden(id: String): Boolean = id in readHidden() && Device.hiddenForUser(id)

    private fun protectedApps() = ROOT_APPS + NIXUP + listOfNotNull(Device.hiddenMagiskApp())

    /** A manual freeze has no replacement ready for the current launcher or keyboard. Recheck at the time of the tap. */
    private fun freezable(): Set<String> {
        val launchers = runCatching { Device.roleHolders("android.app.role.HOME") }.getOrNull() ?: return emptySet()
        val profile = File(data, "profile.json")
        val android = if (profile.isFile) JSONObject(profile.readText()).optJSONObject("android") else null
        val stays = protectedApps() + launchers + Device.deviceAdmins() + Device.secureSetting("default_input_method").substringBefore('/')
        return Device.userApps() - stays - appsOfUsers(android)
    }

    /** The app reads disabled states from Android. Only the older hidden apps are missing from its package list. */
    fun appsJson(): JSONObject {
        val hidden = JSONArray()
        for (id in readHidden().filter { Device.hiddenForUser(it) }) {
            hidden.put(JSONObject().put("id", id).put("name", Device.label(id, hidden = true) ?: id))
        }
        return JSONObject().put("hidden", hidden).put("freezable", JSONArray(freezable()))
    }

    /** A manual change does not alter the config or overwrite the original state saved by a build. */
    fun setFrozen(id: String, freeze: Boolean): Int {
        if (!PACKAGE_NAME.matches(id)) throw Stop("Invalid package name: $id")
        if (freeze) {
            if (id !in freezable()) throw Stop("$id cannot be frozen. It is protected or no longer installed.")
        } else if (isHidden(id)) {
            if (!unhide(id)) return 1
        } else if (id !in Device.userApps()) {
            throw Stop("$id is not an installed user app")
        }
        val state = if (freeze) PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        Device.setEnabledState(id, state)
        if (Device.dump(id)?.enabled != state) throw Stop("Android could not ${if (freeze) "disable" else "enable"} $id", 1)
        Out.line(if (freeze) "✔ Disabled $id" else "✔ Enabled $id")
        return 0
    }

    /** Select unlisted apps on every build, including apps the user enabled in Apps after the previous build. */
    fun plan(listed: Set<String>, homeApp: String?, keyboardApp: String?, problems: MutableList<String>) {
        val recorded = readHidden()
        val hidden = recorded.filter { Device.hiddenForUser(it) }.toSet()
        stale = recorded - hidden
        val toDisable = linkedSetOf<String>()
        val warnings = ArrayList<String>()
        if (keep != null) {
            val users = Device.userApps() + hidden
            val stays = protectedApps()
            val admins = Device.deviceAdmins()
            val launchers = runCatching { Device.roleHolders("android.app.role.HOME") }.getOrNull()
            val keyboard = Device.secureSetting("default_input_method").substringBefore('/')
            val why = "no list of android.packages has it, nor android.strict.keep"
            for (id in users.sorted()) {
                if (id in listed || id in keep || id in stays) continue
                val refused = when {
                    id == homeApp -> "android.apps.\"$id\".defaultFor: $id is to be the home app, and strict would disable it ($why): list it, or add it to android.strict.keep"
                    launchers.orEmpty().contains(id) && homeApp == null ->
                        "android.strict: $id is the launcher in use, and strict would disable it ($why): list it, add it to android.strict.keep, or make another app the home app (android.apps.<app>.defaultFor = [ \"home\" ])"
                    id == keyboardApp -> "android.settings.keyboard.default: it is $id's keyboard, and strict would disable $id ($why): list it, or add it to android.strict.keep"
                    id == keyboard && keyboardApp == null ->
                        "android.strict: $id's keyboard is the one in use, and strict would disable it ($why): list it, add it to android.strict.keep, or set another keyboard (android.settings.keyboard.default)"
                    else -> null
                }
                when {
                    refused != null -> problems += refused
                    id in admins -> warnings += "android.strict: $id is a device admin app, which Android does not let go, so it is left: add it to android.strict.keep, " +
                        "or let it go in Settings → Security → Device admin apps"
                    else -> toDisable += id
                }
            }
            // Never treat a failed lookup as turning strict mode off. That would re-enable previously disabled apps.
            if (launchers == null && toDisable.isNotEmpty()) {
                problems += "android.strict: cannot check the active launcher. Try building again."
            }
        }
        disabling = toDisable
        migrating = hidden intersect disabling
        bringingBack = hidden - migrating
        if (migrating.isNotEmpty()) Out.line("Strict: switching hidden apps to disabled: ${migrating.joinToString(", ")}")
        if (bringingBack.isNotEmpty()) Out.line("Strict: bringing back ${bringingBack.joinToString(", ")}")
        warnings.forEach { Out.line("⚠ $it") }
    }

    fun bringBack(): Int {
        if (stale.isNotEmpty()) writeHidden(readHidden() - stale.toSet())
        return bringingBack.count { !unhide(it) }
    }

    /** Never expose an old hidden app while it can still run. Failed migrations stay recorded for the next build. */
    fun finishMigration(): Int = migrating.count { id ->
        if (Device.dump(id, includeHidden = true)?.enabled in 2..4) !unhide(id)
        else {
            Out.line("✘ $id is still hidden because Android did not disable it")
            true
        }
    }

    /** Brings back every app it hid (the module is being removed); one no longer hidden is let go. Returns how many failed. */
    fun restoreAll(): Int {
        val (hidden, stale) = readHidden().partition { Device.hiddenForUser(it) }
        if (stale.isNotEmpty()) writeHidden(readHidden() - stale.toSet())
        return hidden.count { !unhide(it) }
    }

    private fun unhide(id: String): Boolean {
        Device.unhide(id)
        if (!Device.installedForUser(id)) {
            Out.line("✘ Could not bring $id back")
            return false
        }
        writeHidden(readHidden() - id)
        Out.line("✔ Unhid $id")
        return true
    }

    private fun readHidden(): List<String> = if (hiddenFile.isFile) hiddenFile.readLines().filter { PACKAGE_NAME.matches(it) } else emptyList()

    private fun writeHidden(ids: List<String>) {
        if (ids.isEmpty()) hiddenFile.delete() else writeWhole(hiddenFile, ids.distinct().joinToString("") { "$it\n" })
    }

    companion object {
        fun appsOfUsers(android: JSONObject?): Set<String> = android?.optJSONObject("users")?.optJSONArray("apps")?.let { apps ->
            (0 until apps.length()).map { apps.getJSONObject(it).getString("app") }.toSet()
        }.orEmpty()

        private const val NIXUP = "dev.nixup.manager"

        /** The root solutions' own apps (Magisk and its forks, KernelSU and its forks, APatch), which strict always leaves. */
        private val ROOT_APPS = setOf(
            "com.topjohnwu.magisk", "io.github.vvb2060.magisk", "io.github.huskydg.magisk",
            "me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra", "me.bmax.apatch",
        )
    }
}
