package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;

/** Last to see each packet, so a spawn cancelled by another plugin is not counted as held by the client. */
final class EntityHook extends PacketListenerAbstract {

    private final ClientEntities entities;

    EntityHook(ClientEntities entities) {
        super(PacketListenerPriority.MONITOR);
        this.entities = entities;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.isCancelled()) {
            return;
        }
        PacketTypeCommon type = event.getPacketType();
        if (type == PacketType.Play.Server.SPAWN_ENTITY
            || type == PacketType.Play.Server.SPAWN_LIVING_ENTITY
            || type == PacketType.Play.Server.SPAWN_PLAYER
            || type == PacketType.Play.Server.SPAWN_PAINTING
            || type == PacketType.Play.Server.SPAWN_EXPERIENCE_ORB) {
            entities.onSpawn(event);
        } else if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
            entities.onDestroy(event);
        }
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        entities.forget(event.getUser());
    }
}
