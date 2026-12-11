package com.purposegate

/** Builds a root-owned recovery script before making any device change. */
internal object CapsuleRoot {
    private const val Directory = "/data/adb/service.d"
    private const val Apps = "$Directory/purposegate-capsule-apps.sh"
    private const val Gray = "$Directory/purposegate-capsule-gray.sh"
    private const val BreakGray = "$Directory/purposegate-screen-break-gray.sh"
    private var screenBreakGrayRequested = false
    private val packagePattern = Regex("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*")

    fun ready(): Boolean = runRootCommand(
        """test "§(id -u)" = 0 && test "§(am get-current-user)" = 0 &&
            test -d /data/adb && mkdir -p '$Directory' && test -w '$Directory' &&
            command -v nohup >/dev/null && cmd package list packages --user 0 >/dev/null""".replace('§', '$'),
        timeoutSeconds = 8
    )

    fun suspendApps(packages: List<String>, end: Long): Boolean {
        if (packages.isEmpty() || packages.any { !it.matches(packagePattern) }) return false
        val targets = packages.joinToString(" ")
        val restore = """
            installed=§(cmd package list packages --user 0) || exit 1
            set --
            for pkg in $targets; do
                if printf '%s\n' "§installed" | grep -Fqx "package:§pkg"; then
                    set -- "§@" "§pkg"
                fi
            done
            if [ "§#" -gt 0 ]; then
                cmd package unsuspend --user 0 "§@" >/dev/null 2>&1 || exit 1
            fi
        """.trimIndent()
        val apply = """
            test "§(date +%s)" -lt ${end / 1000} || exit 1
            result=§(cmd package suspend --user 0 $targets 2>&1) || exit 1
            if [ "§(date +%s)" -ge ${end / 1000} ]; then
                cmd package unsuspend --user 0 $targets >/dev/null 2>&1
                exit 1
            fi
            printf '%s\n' "§result" | grep -q 'new suspended state: true'
        """.trimIndent()
        return install(Apps, end, restore, apply)
    }

    @Synchronized
    fun grayscale(end: Long): Boolean {
        // Both features write the same system setting. Sleep takes ownership of its snapshot.
        if (!restore(BreakGray)) return false
        return installGrayscale(Gray, end)
    }

    @Synchronized
    fun setScreenBreakGrayscale(enabled: Boolean) {
        screenBreakGrayRequested = enabled
        if (enabled) applyScreenBreakGrayscale() else restore(BreakGray)
    }

    private fun applyScreenBreakGrayscale() {
        if (!screenBreakGrayRequested || !ready()) return
        // While sleep owns grayscale it also owns restoration of the previous color settings.
        if (runRootCommand("test -f '$Gray' || test -f '$BreakGray'", timeoutSeconds = 8)) return
        val expiresAt = System.currentTimeMillis() + 24 * 60 * 60_000L
        if (!installGrayscale(BreakGray, expiresAt, android.os.Process.myPid())) restore(BreakGray)
    }

    private fun installGrayscale(path: String, end: Long, ownerPid: Int? = null): Boolean = install(
        path, end,
        """
            current || exit 0
            restore_setting accessibility_display_daltonizer "§old_mode" || exit 1
            restore_setting accessibility_display_daltonizer_enabled "§old_enabled"
        """.trimIndent(),
        """
            settings --user 0 put secure accessibility_display_daltonizer 0
            settings --user 0 put secure accessibility_display_daltonizer_enabled 1
            test "§(settings --user 0 get secure accessibility_display_daltonizer)" = 0
            test "§(settings --user 0 get secure accessibility_display_daltonizer_enabled)" = 1
        """.trimIndent(),
        snapshotSettings = true, ownerPid = ownerPid
    )

    fun restoreApps(): Boolean = restore(Apps)

    @Synchronized
    fun restoreGray(resumeScreenBreak: Boolean = true): Boolean {
        val restored = restore(Gray)
        if (restored && resumeScreenBreak) applyScreenBreakGrayscale()
        return restored
    }

    private fun restore(path: String): Boolean = runRootCommand(
        """test "§(id -u)" = 0 && { test ! -f '$path' || /system/bin/sh '$path' --restore; }"""
            .replace('§', '$'), timeoutSeconds = 25
    )

    private fun install(
        path: String,
        end: Long,
        restore: String,
        apply: String,
        snapshotSettings: Boolean = false,
        ownerPid: Int? = null
    ): Boolean {
        val checkOwner = ownerPid?.let { "test -d /proc/$it || break" }.orEmpty()
        val generation = java.util.UUID.randomUUID().toString()
        val snapshot = if (snapshotSettings) """
            old_mode=§(settings --user 0 get secure accessibility_display_daltonizer)
            old_enabled=§(settings --user 0 get secure accessibility_display_daltonizer_enabled)
            case "§old_mode:§old_enabled" in *[!0-9:nul-]*) exit 1 ;; esac
            printf 'old_mode=%s\nold_enabled=%s\n' "§old_mode" "§old_enabled" >> "§temp"
        """.trimIndent() else ""
        return runRootCommand(
            """
            |set -e
            |test "§(id -u)" = 0
            |test "§(am get-current-user)" = 0
            |test -d '$Directory'
            |test ! -e '$path'
            |test "§(date +%s)" -lt ${end / 1000}
            |umask 077
            |temp=§(mktemp '$Directory/.purposegate-capsule.XXXXXX')
            |trap 'rm -f "§temp"' EXIT
            |printf '#!/system/bin/sh\n# %s\n' '$generation' > "§temp"
            |$snapshot
            |cat >> "§temp" <<'CAPSULE_RECOVERY'
            |PATH=/system/bin:/system/xbin
            |current() { test "§(sed -n '2p' '$path' 2>/dev/null)" = "# $generation"; }
            |current || exit 0
            |if [ "§1" = --wait ]; then
            |    while current; do
            |        $checkOwner
            |        remaining=§((${end / 1000} - §(date +%s)))
            |        [ "§remaining" -gt 0 ] || break
            |        [ "§remaining" -le 60 ] || remaining=60
            |        sleep "§remaining"
            |    done
            |fi
            |current || exit 0
            |while ! cmd package list packages --user 0 >/dev/null 2>&1; do
            |    current || exit 0
            |    [ "§1" != --restore ] || exit 1
            |    sleep 5
            |done
            |current || exit 0
            |restore_setting() {
            |    if [ "§2" = null ]; then
            |        settings --user 0 delete secure "§1" >/dev/null
            |    else
            |        settings --user 0 put secure "§1" "§2"
            |    fi
            |}
            |if (
            |$restore
            |); then
            |    current && rm -f '$path'
            |else
            |    exit 1
            |fi
            |CAPSULE_RECOVERY
            |/system/bin/sh -n "§temp"
            |chmod 700 "§temp"
            |mv "§temp" '$path'
            |nohup /system/bin/sh '$path' --wait </dev/null >/dev/null 2>&1 &
            |kill -0 "§!" || exit 1
            |$apply
            """.trimMargin().replace('§', '$'),
            timeoutSeconds = 25
        )
    }
}