package com.purposegate

/** Uses the system task removal command exposed in ActivityManager's shell help. */
internal object StrictTaskExit {
    private val packageNamePattern = Regex("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*")

    fun isSupported(): Boolean = runRootCommand(
        """test "§(id -u)" = 0 && cmd activity help 2>&1 | grep -q 'Remove stack'"""
            .replace('§', '$'),
        timeoutSeconds = 20
    )

    fun removeForegroundTask(packageName: String, verifyRemoval: Boolean = false): Boolean {
        if (!packageName.matches(packageNamePattern)) return false
        val command = """
            test "§(id -u)" = 0 || exit 1
            user=§(am get-current-user)
            case "§user" in ''|*[!0-9]*) exit 1 ;; esac
            task=§(dumpsys activity activities | awk -v pkg='$packageName' -v user="§user" '
                /topResumedActivity=/ {
                    count++
                    for (i = 2; i < NF; i++) {
                        split(§i, component, "/")
                        if (§(i-1) == "u" user && component[1] == pkg && component[2] != "" &&
                            §(i+1) ~ /^t[0-9]+[}]?§/) {
                            task = §(i+1)
                            gsub(/[^0-9]/, "", task)
                        }
                    }
                }
                END { if (count == 1 && task != "") print task }
            ')
            case "§task" in ''|*[!0-9]*) exit 1 ;; esac
            test "§(am get-current-user)" = "§user" || exit 1
            cmd activity stack remove "§task" >/dev/null 2>&1 || exit 1
            if [ "${if (verifyRemoval) 1 else 0}" = 1 ]; then
                recents=§(dumpsys activity recents) || exit 1
                printf '%s\n' "§recents" | grep -q 'ACTIVITY MANAGER RECENT TASKS' || exit 1
                if printf '%s\n' "§recents" | grep -Eq "Task\{[^}]* #§task([ }:]|§$)"; then
                    exit 1
                fi
            fi
            exit 0
        """.trimIndent().replace('§', '$')
        return runRootCommand(command, timeoutSeconds = 5)
    }
}
