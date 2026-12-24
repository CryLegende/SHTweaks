package org.Cry_Legende.sHTweaks.modules;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Fichiers de données écrits par les modules (blocs en attente, choix des joueurs, plaques de saut...). */
final class DataFiles {

    private DataFiles() {
    }

    /**
     * Écrit le texte à côté du fichier, puis le met à sa place d'un coup : une écriture interrompue (disque plein, arrêt
     * brutal) laisse l'ancien fichier entier. Une écriture à la fois : deux modules, ou l'ancien et le nouveau pendant un
     * reload, ne se mélangent pas.
     */
    static synchronized void write(Path file, String text) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
