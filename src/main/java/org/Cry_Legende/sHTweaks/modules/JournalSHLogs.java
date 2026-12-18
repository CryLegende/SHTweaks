package org.Cry_Legende.sHTweaks.modules;

import org.Cry_Legende.sHLogs.api.SHLogsAPI;

/** Seule classe qui touche SHLogs : chargée seulement quand il est sur le serveur. */
final class JournalSHLogs {

    private JournalSHLogs() {
    }

    static void write(String folder, String file, String line) {
        SHLogsAPI.log(folder, file, line);
    }
}
