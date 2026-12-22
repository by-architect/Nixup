package dev.nixup.manager

import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Apps tab works without a backup repository. Android lists enabled and disabled apps. Nixup's root engine
 * also knows which apps earlier builds hid and which ones can safely be disabled. Snapshots arrive separately.
 */
class AppsPane(private val activity: MainActivity, root: View, private val runner: Runner) {
    private val status: TextView = root.findViewById(R.id.apps_status)
    private val list: ListView = root.findViewById(R.id.apps_list)
    private val result: View = root.findViewById(R.id.apps_result)
    private val output: TextView = root.findViewById(R.id.apps_output)
    private val scroll: ScrollView = root.findViewById(R.id.apps_scroll)
    private val all: Button = root.findViewById(R.id.backup_all)
    private val pick: Button = root.findViewById(R.id.backup_pick)
    private val refresh: Button = root.findViewById(R.id.apps_refresh)
    private var installed = emptyMap<String, ApplicationInfo>()
    private var names = emptyMap<String, String>()
    private var hidden = emptySet<String>()
    private var freezable = emptySet<String>()
    private var appsProblem: String? = null
    private var backupProblem: String? = null
    private var info: JSONObject? = null
    private var snapshots: List<Snapshot>? = null
    private var snapshotsProblem: String? = null
    private var query = ""
    private var generation = 0
    private var loading = false

    // Only build views and load icons for rows on screen, even when hundreds of packages match the search.
    private val rows = mutableListOf<() -> View>()
    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) = getItem(position).invoke()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = false
    }

    class Snapshot(
        val id: String, val time: Long, val app: String?, val versionCode: Long?, val versionName: String?,
        val parts: List<String>?, val folder: String?,
    )

    init {
        list.adapter = adapter
        all.setOnClickListener { backUp(emptyList(), null) }
        pick.setOnClickListener { pick() }
        refresh.setOnClickListener { load() }
        root.findViewById<Button>(R.id.apps_close_result).setOnClickListener { result.visibility = View.GONE }
        Ui.onSearch(root.findViewById(R.id.apps_search)) {
            query = it
            showRows()
            list.setSelection(0)
        }
        setRunning(false)
    }

    fun load() {
        val request = ++generation
        loading = true
        status.setText(R.string.reading)
        setRunning(runner.running)
        runner.background {
            val pm = activity.packageManager
            val packages = pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS).associateBy { it.packageName }
            val labels = packages.values.filter {
                it.packageName != activity.packageName && (it.flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
                    it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0)
            }.associate { it.packageName to it.loadLabel(pm).toString() }
            val said = StringBuilder()
            val exit = Root.run(Root.ENGINE + "apps --json 2>&1") { said.appendLine(it) }
            val state = Runner.json(said.toString())
            val older = objects(state?.optJSONArray("hidden")).associate { it.getString("id") to it.getString("name") }
            activity.runOnUiThread {
                if (activity.isDestroyed || request != generation) return@runOnUiThread
                installed = packages
                names = labels + older
                hidden = older.keys
                freezable = state?.optJSONArray("freezable")?.let { strings(it).toSet() }.orEmpty()
                appsProblem = when {
                    exit == null -> activity.getString(R.string.no_root)
                    state == null -> activity.getString(R.string.apps_unavailable)
                    else -> null
                }
                loading = false
                info = null
                snapshots = null
                snapshotsProblem = null
                backupProblem = if (exit == null) null else activity.getString(R.string.reading_backups)
                show()
                if (exit != null) readStatus(request)
            }
        }
    }

    private fun readStatus(request: Int) {
        runner.read(Root.MODULE + "sh \$d/backup.sh app status --json 2>&1") { exit, said ->
            if (request != generation) return@read
            val json = Runner.json(said)
            info = json?.takeIf { it.optBoolean("configured") }
            backupProblem = when {
                exit == null -> activity.getString(R.string.no_root)
                json == null -> Runner.lastLine(said)
                info == null -> activity.getString(R.string.backups_none)
                else -> null
            }
            show()
            if (info != null) readSnapshots(request)
        }
    }

    private fun readSnapshots(request: Int) {
        runner.read(Root.MODULE + "sh \$d/backup.sh app list --json 2>&1") { _, said ->
            if (request != generation) return@read
            val array = Runner.json(said)?.optJSONArray("snapshots")
            if (array == null) {
                snapshotsProblem = Runner.lastLine(said).ifEmpty { "?" }
            } else {
                snapshots = objects(array).map { s ->
                    Snapshot(
                        s.getString("id"), s.optLong("time"), s.optString("app").ifEmpty { null },
                        if (s.has("versionCode")) s.optLong("versionCode") else null, s.optString("versionName").ifEmpty { null },
                        s.optJSONArray("parts")?.let { strings(it) }, s.optString("folder").ifEmpty { null },
                    )
                }
            }
            if (info != null) show()
        }
    }

    private fun show() {
        val config = info
        status.text = listOfNotNull(
            appsProblem, backupProblem,
            config?.let { activity.getString(R.string.backups_repository, it.optString("repository")) },
            activity.getString(R.string.backups_locked).takeIf { config?.optBoolean("unlocked", true) == false },
            config?.optString("waiting")?.takeIf { it.isNotEmpty() }?.let { activity.getString(R.string.backups_waiting, it) },
            when {
                snapshotsProblem != null -> activity.getString(R.string.backups_unreadable, snapshotsProblem)
                config != null && snapshots == null -> activity.getString(R.string.reading_backups)
                else -> null
            },
        ).joinToString("\n")
        showRows()
    }

    private fun frozen(id: String) = id in hidden || installed[id]?.enabled == false

    /** Merge by package or folder so a manual backup never adds a second row for an installed app. */
    private fun showRows() {
        rows.clear()
        val configured = objects(info?.optJSONArray("apps")).associateBy { it.getString("id") }
        val folders = objects(info?.optJSONArray("folders")).associateBy { it.getString("path") }
        val appBackups = snapshots.orEmpty().filter { it.app != null }.groupBy { it.app!! }
        val folderBackups = snapshots.orEmpty().filter { it.folder != null }.groupBy { it.folder!! }
        val ids = (names.keys + configured.keys + appBackups.keys).sortedBy { label(it).lowercase() }
        fun section(title: Int, apps: List<String>, paths: Collection<String> = emptyList()) {
            val start = rows.size
            for (id in apps) {
                val mine = appBackups[id].orEmpty()
                val name = label(id)
                val subtitle = listOfNotNull(
                    id.takeIf { it != name },
                    when {
                        id in hidden && mine.isNotEmpty() -> activity.getString(R.string.app_frozen_restore)
                        frozen(id) -> activity.getString(R.string.app_frozen)
                        id !in installed -> activity.getString(R.string.not_installed)
                        else -> null
                    },
                    configured[id]?.let { appStatus(it) },
                    countLine(mine),
                ).joinToString("\n")
                if (Ui.matches(query, name, subtitle)) rows += { appRow(id, name, subtitle, id in configured, mine.isNotEmpty()) }
            }
            for (path in paths) {
                val mine = folderBackups[path].orEmpty()
                val line = folders[path]?.let { lastLine(it.optLong("last"), null) }
                val subtitle = listOfNotNull(line, countLine(mine)).joinToString("\n")
                if (Ui.matches(query, path, subtitle)) rows += { folderRow(path, subtitle, mine.isNotEmpty()) }
            }
            if (rows.size > start) rows.add(start) { Ui.heading(activity, activity.getString(title)) }
        }
        val (disabled, rest) = ids.partition { frozen(it) }
        val (scheduled, others) = rest.partition { it in configured }
        val (available, missing) = others.partition { it in installed }
        section(R.string.apps_frozen, disabled)
        section(R.string.backups_apps, scheduled)
        section(R.string.backups_folders, emptyList(), folders.keys)
        section(R.string.apps_installed, available)
        section(R.string.backups_other, missing, (folderBackups.keys - folders.keys).sorted())
        if (rows.isEmpty() && query.isNotEmpty()) rows += { Ui.noMatch(activity, query) }
        setRunning(runner.running)
    }

    private fun appStatus(app: JSONObject): String {
        val reason = app.optString("reason")
        val due = if (app.optBoolean("due")) activity.getString(R.string.backup_due, reason) else activity.getString(R.string.backup_not_due, reason)
        return lastLine(app.optLong("last"), app.optString("when")) + " · " + due
    }

    private fun lastLine(last: Long, `when`: String?): String =
        listOfNotNull(
            if (last > 0) activity.getString(R.string.backed_up_last, Ui.ago(last)) else activity.getString(R.string.backed_up_never),
            `when`?.ifEmpty { null },
        ).joinToString(" · ")

    /** How many backups there are, and from when the newest is. */
    private fun countLine(mine: List<Snapshot>): String? = when {
        snapshots == null -> null
        mine.isEmpty() -> activity.getString(R.string.no_backups_yet)
        else -> activity.getString(
            R.string.backups_count_newest, activity.resources.getQuantityString(R.plurals.backup_count, mine.size, mine.size), Ui.date(mine.maxOf { it.time }),
        )
    }

    private fun button(text: Int, click: () -> Unit) = Ui.button(activity, activity.getString(text), click = click).apply {
        isEnabled = !runner.running && !loading
    }

    private fun appRow(id: String, name: String, subtitle: String, configured: Boolean, hasBackups: Boolean): View {
        val buttons = mutableListOf<Button>()
        val userApp = installed[id]?.let { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 } == true
        if (appsProblem == null && (id in hidden || (userApp && frozen(id)) || id in freezable)) {
            val freeze = !frozen(id)
            buttons += button(if (freeze) R.string.freeze else R.string.unfreeze) { changeState(id, freeze) }
        }
        if (info != null && (id in installed || id in hidden)) {
            buttons += button(R.string.backup) {
                if (configured) backUp(listOf(id), null) else pickParts(listOf(id))
            }
        }
        if (hasBackups && id !in hidden) buttons += button(R.string.restore) { restoreApp(id) }
        val icon = installed[id]?.loadIcon(activity.packageManager) ?: activity.packageManager.defaultActivityIcon
        return Ui.row(activity, name, subtitle, buttons, below = true, icon = icon).apply { setBackgroundResource(R.drawable.bg_card) }
    }

    private fun folderRow(path: String, subtitle: String, hasBackups: Boolean): View {
        val buttons = mutableListOf(button(R.string.backup) { backUp(listOf(path), null) })
        if (hasBackups) buttons += button(R.string.restore) { restoreFolder(path) }
        return Ui.row(activity, path, subtitle, buttons, below = true, icon = activity.getDrawable(R.drawable.ic_folder_badge))
            .apply { setBackgroundResource(R.drawable.bg_card) }
    }

    fun setRunning(on: Boolean) {
        val ready = !on && !loading
        refresh.isEnabled = ready
        pick.isEnabled = ready && info != null
        all.isEnabled = pick.isEnabled && ((info?.optJSONArray("apps")?.length() ?: 0) > 0 || (info?.optJSONArray("folders")?.length() ?: 0) > 0)
        adapter.notifyDataSetChanged()
    }

    private fun run(command: String, starting: Int) {
        result.visibility = View.VISIBLE
        runner.run(command, activity.getString(starting), output, scroll) { load() }
    }

    private fun changeState(id: String, freeze: Boolean) {
        val action = if (freeze) R.string.freeze else R.string.unfreeze
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(if (freeze) R.string.freeze_title else R.string.unfreeze_title, label(id)))
            .setMessage(if (freeze) R.string.freeze_message else R.string.unfreeze_message)
            .setPositiveButton(action) { _, _ ->
                val verb = if (freeze) "freeze" else "unfreeze"
                run(Root.ENGINE + "$verb ${ConfigSource.quote(id)} 2>&1", action)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Backing up by hand.

    /** Backs up [names] (none: all of the config's), each app with [parts] (null: its settings, or android.backup.defaults). */
    private fun backUp(names: List<String>, parts: List<String>?) {
        val args = listOfNotNull(parts?.let { "--parts=" + it.joinToString(",") }) + names
        run(
            Root.MODULE + "sh \$d/backup.sh app now${args.joinToString("") { " " + ConfigSource.quote(it) }} 2>&1",
            R.string.backing_up,
        )
    }

    /** Back up…: apps, picked from the installed ones, with the parts picked; or a folder, from the system's folder picker. */
    private fun pick() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.pick_what)
            .setItems(arrayOf(activity.getString(R.string.pick_apps_item), activity.getString(R.string.pick_folder_item))) { _, which ->
                if (which == 0) pickApps() else activity.pickFolder()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickApps() {
        if (names.isEmpty()) return toast(activity.getString(R.string.no_apps))
        Ui.pickMany(
            activity, activity.getString(R.string.pick_apps), activity.getString(R.string.search_apps),
            names.entries.sortedBy { it.value.lowercase() }.map { (id, name) -> id to "$name\n$id" }, activity.getString(R.string.ok),
        ) { ids -> if (ids.isNotEmpty()) pickParts(ids) }
    }

    /** What to take of the apps picked, as android.backup.defaults says to start with. */
    private fun pickParts(ids: List<String>) {
        val defaults = info?.optJSONArray("defaults")?.let { strings(it) } ?: listOf("apk", "data", "deviceData", "storage")
        val checked = BooleanArray(PARTS.size) { PARTS[it] in defaults }
        AlertDialog.Builder(activity)
            .setTitle(R.string.pick_parts)
            .setMultiChoiceItems(PARTS.map { partName(it) }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(R.string.backup) { _, _ ->
                val parts = PARTS.filterIndexed { i, _ -> checked[i] }
                if (parts.isNotEmpty()) backUp(ids, parts)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** A folder from the system's folder picker (see MainActivity.pickFolder). */
    fun folderPicked(uri: Uri) {
        val path = ConfigSource.treePath(uri) ?: return toast(activity.getString(R.string.not_a_folder))
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.backup_folder_title, path))
            .setMessage(R.string.backup_folder_message)
            .setPositiveButton(R.string.backup) { _, _ -> backUp(listOf(path), null) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Restoring.

    /** An app's backups, newest first, to pick one from; then what to bring back of it. */
    private fun restoreApp(id: String) {
        val mine = snapshots.orEmpty().filter { it.app == id }.sortedByDescending { it.time }
        if (mine.isEmpty()) return
        val installed = installed(id)?.first
        // A backup of a newer version than the one installed brings its data back only with its APK.
        val items = mine.map { s ->
            activity.getString(R.string.snapshot_item, Ui.date(s.time), version(s)) +
                (if (installed != null && s.versionCode != null && s.versionCode > installed) activity.getString(R.string.snapshot_newer) else "")
        }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.restore_which, label(id)))
            .setItems(items.toTypedArray()) { _, i -> partsOf(id, mine[i], installed) { parts, apk -> restoreParts(id, mine[i], parts, apk, installed) } }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * What a backup can bring back: its parts, and the backup the app's APK would come from (its own, else another of
     * the app's, as the engine picks it). Its tags say both when it has the APK, or when the app needs none (installed,
     * at a version that reads the backup's data); else the engine is asked, which reads backups made before the tags too.
     */
    private fun partsOf(id: String, snapshot: Snapshot, installed: Long?, then: (List<String>, Snapshot?) -> Unit) {
        val tagged = snapshot.parts
        val needsApk = installed == null || (snapshot.versionCode != null && snapshot.versionCode > installed)
        if (tagged != null && ("apk" in tagged || !needsApk)) return then(tagged, snapshot.takeIf { "apk" in tagged })
        Toast.makeText(activity, R.string.reading, Toast.LENGTH_SHORT).show()
        runner.read(Root.MODULE + "sh \$d/backup.sh app parts ${ConfigSource.quote(id)} ${ConfigSource.quote(snapshot.id)} --json 2>&1") { _, said ->
            val json = Runner.json(said)
            val parts = json?.optJSONArray("parts")?.let { strings(it) } ?: return@read toast(Runner.lastLine(said))
            // (A module from before it said where the APK comes from says the parts alone: the backup's own APK, if any.)
            val apk = json.optJSONObject("apk")?.let { a ->
                snapshots.orEmpty().firstOrNull { it.id == a.optString("id") } ?: Snapshot(
                    a.optString("id"), a.optLong("time"), id, if (a.has("versionCode")) a.optLong("versionCode") else null,
                    a.optString("versionName").ifEmpty { null }, null, null,
                )
            } ?: snapshot.takeIf { "apk" in parts }
            then(parts, apk)
        }
    }

    /**
     * What to bring back: the parts the backup has, and its APK when a backup has it ([apk]: this one, or another);
     * the APK picked to start with when the app is missing or older. An app that is not installed comes back with its
     * APK first, so that one cannot be left out; when no backup has its APK, it is not found.
     */
    private fun restoreParts(id: String, snapshot: Snapshot, parts: List<String>, apk: Snapshot?, installed: Long?) {
        if (installed == null && apk == null) return notFound(id)
        val has = PARTS.filter { (it == "apk" && apk != null) || (it != "apk" && it in parts) }
        if (has.isEmpty()) return toast(activity.getString(R.string.parts_unknown))
        val names = has.map { part ->
            if (part == "apk" && apk != null && apk.id != snapshot.id) activity.getString(R.string.part_apk_from, Ui.date(apk.time)) else partName(part)
        }
        val needed = { i: Int -> has[i] == "apk" && installed == null }
        val checked = BooleanArray(has.size) { i ->
            has[i] != "apk" || installed == null || (snapshot.versionCode != null && snapshot.versionCode > installed)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.restore_parts)
            .setMultiChoiceItems(names.toTypedArray(), checked) { dialog, i, on ->
                if (!on && needed(i)) {
                    // The dialog marks the array itself before telling: both get it back.
                    checked[i] = true
                    (dialog as AlertDialog).listView.setItemChecked(i, true)
                    toast(activity.getString(R.string.restore_apk_needed))
                } else {
                    checked[i] = on
                }
            }
            .setPositiveButton(R.string.restore) { _, _ ->
                val chosen = has.filterIndexed { i, _ -> checked[i] }
                if (chosen.isNotEmpty()) confirmRestore(id, snapshot, chosen, apk)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** An app that is not installed and whose backups have no APK: it cannot come back until it is installed. */
    private fun notFound(id: String) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.restore_not_found_title)
            .setMessage(activity.getString(R.string.restore_not_found_message, label(id)))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun confirmRestore(id: String, snapshot: Snapshot, parts: List<String>, apk: Snapshot?) {
        // Its folders are replaced; its accounts come back where they are missing (one on the phone stays as it is).
        val data = parts.filter { it != "apk" && it != "accounts" }
        val apkLine = apk?.takeIf { "apk" in parts }?.let {
            if (it.id == snapshot.id) activity.getString(R.string.restore_confirm_apk, version(it))
            else activity.getString(R.string.restore_confirm_apk_from, version(it), Ui.date(it.time))
        }
        val message = listOfNotNull(
            apkLine,
            activity.getString(R.string.restore_confirm_data, data.joinToString(", ") { shortPartName(it) }).takeIf { data.isNotEmpty() },
            activity.getString(R.string.restore_confirm_accounts).takeIf { "accounts" in parts },
        ).joinToString("\n\n")
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.restore_confirm_title, label(id), Ui.date(snapshot.time)))
            .setMessage(message)
            .setPositiveButton(R.string.restore) { _, _ ->
                val args = listOf(id, snapshot.id, "--parts=" + parts.joinToString(",")).joinToString(" ") { ConfigSource.quote(it) }
                run(Root.MODULE + "sh \$d/backup.sh app restore $args 2>&1", R.string.restoring)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** A folder's backups, newest first; then whether into the folder itself or into a new one next to it. */
    private fun restoreFolder(folder: String) {
        val mine = snapshots.orEmpty().filter { it.folder == folder }.sortedByDescending { it.time }
        if (mine.isEmpty()) return
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.restore_which, folder))
            .setItems(mine.map { Ui.date(it.time) }.toTypedArray()) { _, i ->
                val snapshot = mine[i]
                val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.ROOT).format(Date())
                val fresh = folder.trimEnd('/') + " " + activity.getString(R.string.restored_suffix, stamp)
                AlertDialog.Builder(activity)
                    .setTitle(activity.getString(R.string.restore_confirm_title, folder, Ui.date(snapshot.time)))
                    .setItems(arrayOf(activity.getString(R.string.restore_folder_into, folder), activity.getString(R.string.restore_folder_new, fresh))) { _, where ->
                        val args = listOfNotNull(folder, snapshot.id, if (where == 1) "--to=$fresh" else null).joinToString(" ") { ConfigSource.quote(it) }
                        run(Root.MODULE + "sh \$d/backup.sh app restore $args 2>&1", R.string.restoring)
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Names.

    /** The installed app's version code and name, or null when it is not installed. */
    private fun installed(id: String): Pair<Long, String>? = try {
        activity.packageManager.getPackageInfo(id, 0).let { it.longVersionCode to (it.versionName ?: it.longVersionCode.toString()) }
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun label(id: String) = names[id] ?: id

    private fun version(snapshot: Snapshot): String = activity.getString(
        R.string.snapshot_version,
        listOfNotNull(snapshot.versionName, snapshot.versionCode?.let { if (snapshot.versionName != null) "($it)" else "$it" }).joinToString(" ")
            .ifEmpty { activity.getString(R.string.unknown) },
    )

    private fun partName(part: String) = activity.getString(
        when (part) {
            "apk" -> R.string.part_apk
            "data" -> R.string.part_data
            "deviceData" -> R.string.part_deviceData
            "storage" -> R.string.part_storage
            "media" -> R.string.part_media
            "accounts" -> R.string.part_accounts
            else -> R.string.part_obb
        },
    )

    private fun shortPartName(part: String) = activity.getString(
        when (part) {
            "data" -> R.string.part_short_data
            "deviceData" -> R.string.part_short_deviceData
            "storage" -> R.string.part_short_storage
            "media" -> R.string.part_short_media
            "accounts" -> R.string.part_short_accounts
            else -> R.string.part_short_obb
        },
    )

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun objects(array: JSONArray?): List<JSONObject> = array?.let { (0 until it.length()).map { i -> it.getJSONObject(i) } } ?: emptyList()

    private fun strings(array: JSONArray): List<String> = (0 until array.length()).map { array.getString(it) }

    companion object {
        /** An app's parts, as backup.sh names them: its APKs, then its data. */
        private val PARTS = listOf("apk", "data", "deviceData", "storage", "media", "obb", "accounts")
    }
}
