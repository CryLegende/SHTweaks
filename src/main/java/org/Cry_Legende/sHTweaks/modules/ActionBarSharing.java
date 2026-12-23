package org.Cry_Legende.sHTweaks.modules;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * La barre d'action est partagée entre tous les plugins. Le serveur (DivineMC, misc.action-bar-courtesy) protège déjà un
 * message ponctuel contre les barres qu'un plugin rafraîchit en boucle : il reste affiché trois secondes, puis la boucle
 * reprend. Il ne protège pas un message ponctuel contre un autre : le dernier envoyé efface celui d'avant, à peine lu.
 * Cette classe lit dans l'état du serveur combien de temps un tel message doit encore rester affiché.
 * <p>
 * Seule classe du plugin qui touche à cet état, cherché une fois par son nom. Sur un serveur qui ne l'a pas (autre
 * version, fork absent), la barre est dite libre et rien d'autre ne change.
 */
final class ActionBarSharing {

    /** Au serveur, un plugin rafraîchit une boucle à partir de son troisième message de suite. */
    private static final int LOOP_FROM = 3;

    /** Accès à l'état de la barre d'un joueur ; null quand le serveur ne l'a pas. */
    private static final Access ACCESS = Access.find();

    private record Access(Method getHandle, Field connection, Field bar, Field owner, Field ownerUntil, Field sources,
                          Field count) {

        static Access find() {
            try {
                Method getHandle = Class.forName(Bukkit.getServer().getClass().getPackage().getName() + ".entity.CraftPlayer")
                        .getMethod("getHandle");
                Field connection = getHandle.getReturnType().getField("connection");
                Field bar = connection.getType().getField("skyhand$actionBar");
                Class<?> state = bar.getType();
                Field owner = open(state, "owner");
                Field ownerUntil = open(state, "ownerUntil");
                Field sources = open(state, "sources");
                Field count = open(Class.forName(state.getName().replace("$State", "$Streak"), false, state.getClassLoader()), "count");
                return new Access(getHandle, connection, bar, owner, ownerUntil, sources, count);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return null;
            }
        }

        private static Field open(Class<?> type, String name) throws NoSuchFieldException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }

    private ActionBarSharing() {
    }

    /**
     * Ticks pendant lesquels le message ponctuel d'un autre plugin occupe encore la barre du joueur ; 0 si elle est libre,
     * si c'est ce plugin qui l'occupe, ou si l'autre ne fait que rafraîchir sa barre (le serveur gère ce cas).
     */
    static int ticksHeld(Player player, String self) {
        Access access = ACCESS;
        if (access == null) {
            return 0;
        }
        try {
            Object bar = access.bar.get(access.connection.get(access.getHandle.invoke(player)));
            // Le serveur garde cet état sous son propre verrou : une barre peut partir de n'importe quel fil
            synchronized (bar) {
                Object owner = access.owner.get(bar);
                if (owner == null || owner.equals(self)) {
                    return 0;
                }
                long nanos = access.ownerUntil.getLong(bar) - System.nanoTime();
                if (nanos <= 0) {
                    return 0;
                }
                Object streak = ((Map<?, ?>) access.sources.get(bar)).get(owner);
                if (streak != null && access.count.getInt(streak) >= LOOP_FROM) {
                    return 0;
                }
                return (int) (nanos / 50_000_000L) + 1;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
    }
}
