package dev.nixup.manager.engine

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Exercise consecutive builds against the same saved app settings, with Android's package state in memory. */
class StrictTest {
    @get:Rule val data = TemporaryFolder()
    private val app = "org.example.notes"
    private val states = mutableMapOf(app to 0)
    private val hidden = mutableSetOf<String>()
    private val journal get() = File(data.root, "hidden")

    @Before fun phone() {
        mockkObject(Device)
        every { Device.userApps() } answers { states.keys - hidden }
        every { Device.hiddenMagiskApp() } returns null
        every { Device.deviceAdmins() } returns emptySet()
        every { Device.roleHolders("android.app.role.HOME") } returns listOf("org.example.home")
        every { Device.secureSetting("default_input_method") } returns "org.example.keyboard/.Input"
        every { Device.hiddenForUser(any()) } answers { firstArg<String>() in hidden }
        every { Device.installedForUser(any()) } answers { firstArg<String>() in Device.userApps() }
        every { Device.unhide(any()) } answers { hidden.remove(firstArg<String>()) }
        every { Device.versionCode(any()) } answers { if (firstArg<String>() in Device.userApps()) 1L else null }
        every { Device.dump(any(), any()) } answers {
            val id = firstArg<String>()
            if (id in hidden && !secondArg<Boolean>()) null
            else states[id]?.let { Device.Dump(emptySet(), emptyMap(), it, false) }
        }
        every { Device.setEnabledState(any(), any()) } answers {
            states[firstArg<String>()] = secondArg()
            true
        }
    }

    @After fun reset() = unmockkObject(Device)

    private fun build(strict: JSONObject? = JSONObject(), listed: Set<String> = emptySet(), apps: JSONObject = JSONObject(), dry: Boolean = false) {
        val plan = Strict(data.root, strict)
        val problems = mutableListOf<String>()
        plan.plan(listed, null, null, problems)
        val settings = AppSettings(data.root, plan.disabling)
        settings.plan(apps, plan.bringingBack, plan.disabling, problems)
        assertTrue(problems.toString(), problems.isEmpty())
        if (dry || (!plan.changes && !settings.changes)) return
        assertEquals(0, plan.bringBack())
        assertEquals(0, settings.apply(apps, plan.disabling))
        assertEquals(0, settings.disableUnlisted())
        assertEquals(0, plan.finishMigration())
    }

    @Test fun manualEnableLastsUntilNextStrictBuild() {
        build(dry = true)
        assertEquals(0, states[app])
        build()
        assertEquals(3, states[app])
        assertFalse(journal.exists())
        assertEquals(0, Strict(data.root).setFrozen(app, false))
        assertEquals(1, states[app])
        build()
        assertEquals(3, states[app])
        build(strict = JSONObject().put("keep", JSONArray(listOf(app))))
        assertEquals(0, states[app])
    }

    @Test fun strictRestoresOnlyStatesItChanged() {
        states[app] = 1
        states["org.example.disabled"] = 3
        build()
        build()
        build(strict = null)
        assertEquals(1, states[app])
        assertEquals(3, states["org.example.disabled"])
    }

    @Test fun previouslyHiddenAppIsDisabledAndCanBeEnabled() {
        journal.writeText("$app\norg.example.gone\n")
        hidden.add(app)
        build()
        assertTrue(hidden.isEmpty())
        assertFalse(journal.exists())
        assertEquals(3, states[app])
        build(listed = setOf(app))
        assertEquals(0, states[app])
    }

    @Test fun unfreezingBeforeMigrationDoesNotExemptAnApp() {
        journal.writeText("$app\n")
        hidden.add(app)
        Strict(data.root).setFrozen(app, false)
        assertTrue(hidden.isEmpty())
        assertEquals(1, states[app])
        build()
        assertEquals(3, states[app])
    }

    @Test fun manualBackupOfUnlistedAppsDoesNotEnableOrScheduleThem() {
        val config = JSONObject().put("repository", "/unused").put("host", "test")
            .put("defaults", JSONObject().put("include", JSONArray(listOf("data"))))
        val backup = Backup.of(data.root, JSONObject().put("backup", config))!!
        assertEquals(listOf("apk", "data"), backup.select(listOf(app), auto = false).apps.getValue(app).parts)
        build()
        val selected = backup.select(listOf(app, "/pictures/"), auto = false, parts = listOf("apk"))
        assertEquals(listOf("apk"), selected.apps.getValue(app).parts)
        assertEquals(listOf("/pictures"), selected.folders)
        assertTrue(selected.strictHidden.isEmpty())
        assertEquals(3, states[app])
        assertTrue(backup.select(emptyList(), auto = false).apps.isEmpty())
        assertThrows(Stop::class.java) { backup.select(listOf("org.example.gone"), auto = false) }
    }

    @Test fun manualBackupCanSelectAnAppHiddenByAnOlderBuild() {
        journal.writeText("$app\n")
        hidden.add(app)
        val config = JSONObject().put("repository", "/unused").put("host", "test")
        val backup = Backup.of(data.root, JSONObject().put("backup", config))!!
        val selected = backup.select(listOf(app), auto = false)
        assertEquals(setOf(app), selected.apps.keys)
        assertEquals(setOf(app), selected.strictHidden)
        assertTrue(app in hidden)
        assertTrue(journal.exists())
    }

    @Test fun manualFreezeIsIndependentOfBackupSettings() {
        val manager = Strict(data.root)
        assertEquals(0, manager.setFrozen(app, true))
        assertEquals(3, states[app])
        assertEquals(0, manager.setFrozen(app, false))
        assertEquals(1, states[app])
        val apps = JSONObject().put(app, JSONObject().put("enabled", false))
        build(listed = setOf(app), apps = apps)
        manager.setFrozen(app, false)
        build(listed = setOf(app), apps = apps)
        assertEquals(3, states[app])
    }

    @Test fun manualFreezeChecksTheActiveLauncherKeyboardAndRootApps() {
        for (id in listOf("org.example.home", "org.example.keyboard", "dev.nixup.manager", "com.topjohnwu.magisk")) {
            states[id] = 0
            assertThrows(Stop::class.java) { Strict(data.root).setFrozen(id, true) }
            assertEquals(0, states[id])
        }
    }

    @Test fun appsTabProtectsAdminAndLoginAppsWithoutABackupConfig() {
        val login = "org.example.login"
        val admin = "org.example.admin"
        states[login] = 0
        states[admin] = 0
        every { Device.deviceAdmins() } returns setOf(admin)
        File(data.root, "profile.json").writeText("""{"android":{"users":{"apps":[{"app":"$login"}]}}}""")
        val manager = Strict(data.root)
        assertEquals(listOf(app), manager.appsJson().strings("freezable"))
        for (id in listOf(admin, login)) assertThrows(Stop::class.java) { manager.setFrozen(id, true) }
    }
}
