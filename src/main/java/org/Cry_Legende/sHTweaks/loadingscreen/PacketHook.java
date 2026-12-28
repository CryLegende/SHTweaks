package org.Cry_Legende.sHTweaks.loadingscreen;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;

/** Only five packet types are looked at, everything else passes untouched. */
final class PacketHook extends PacketListenerAbstract {

    private final Handoffs handoffs;

    PacketHook(Handoffs handoffs) {
        super(PacketListenerPriority.NORMAL);
        this.handoffs = handoffs;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.RESPAWN) {
            handoffs.onRespawnPacket(event);
        } else if (event.getPacketType() == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
            handoffs.onPositionPacket(event);
        } else if (event.getPacketType() == PacketType.Play.Server.UPDATE_ATTRIBUTES) {
            handoffs.onAttributesPacket(event);
        } else if (event.getPacketType() == PacketType.Play.Server.JOIN_GAME) {
            handoffs.onJoinPacket(event);
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PONG) {
            handoffs.onPong(event);
        }
    }
}
