package com.replayexport189.replaymod;

import com.replayexport189.ReplayExportMod;
import com.replaymod.core.versions.MCVer;
import com.replaymod.replaystudio.PacketData;
import com.replaymod.replaystudio.io.ReplayInputStream;
import com.replaymod.replaystudio.protocol.Packet;
import com.replaymod.replaystudio.protocol.PacketType;
import com.replaymod.replaystudio.protocol.packets.PacketPlayerListEntry;
import com.replaymod.replaystudio.protocol.packets.PacketSpawnPlayer;
import com.replaymod.replaystudio.replay.ReplayFile;
import net.minecraft.util.EnumChatFormatting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Everyone who can be seen somewhere in a recording, who recorded it first, then by name. */
final class ReplayPlayers {
    static final class Entry {
        final UUID id;
        String name;
        boolean recorder;

        Entry(UUID id) {
            this.id = id;
        }

        String label() {
            return name + (recorder ? " (made this recording)" : "");
        }
    }

    private ReplayPlayers() {
    }

    /** Never fails: whatever can be read from a damaged recording is listed. */
    static List<Entry> read(ReplayFile file) {
        long started = System.nanoTime();
        Map<UUID, Entry> seen = new HashMap<UUID, Entry>();
        Map<UUID, String> names = new HashMap<UUID, String>();
        int self = Integer.MIN_VALUE;
        try {
            ReplayInputStream in = file.getPacketData(MCVer.getPacketTypeRegistry(true));
            try {
                for (PacketData d; (d = in.readPacket()) != null; ) {
                    Packet p = d.getPacket();
                    try {
                        if (p.getType() == PacketType.JoinGame) {
                            Packet.Reader r = p.reader();
                            int id = r.readInt(); // of the recording player; ReplayMod turns it into -1 - id for its camera
                            self = id < 0 ? -1 - id : id;
                            r.close();
                        } else if (p.getType() == PacketType.SpawnPlayer) {
                            UUID id = UUID.fromString(PacketSpawnPlayer.getPlayerListEntryId(p));
                            Entry e = seen.get(id);
                            if (e == null) seen.put(id, e = new Entry(id));
                            Packet.Reader r = p.reader();
                            e.recorder |= r.readVarInt() == self;
                            r.close();
                        } else if (p.getType() == PacketType.PlayerListEntry) {
                            for (PacketPlayerListEntry e : PacketPlayerListEntry.read(p))
                                if (e.getName() != null) names.put(e.getUuid(), e.getName());
                        }
                    } finally {
                        p.release();
                    }
                }
            } finally {
                in.close();
            }
        } catch (Exception e) {
            ReplayExportMod.LOGGER.warn("Could not read all players from the recording", e);
        }
        List<Entry> list = new ArrayList<Entry>();
        for (Entry e : seen.values()) {
            e.name = EnumChatFormatting.getTextWithoutFormattingCodes(names.get(e.id));
            if (e.name != null) list.add(e); // the game cannot show a player that is not in its player list either
        }
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.recorder != b.recorder) return a.recorder ? -1 : 1;
                int c = a.name.compareToIgnoreCase(b.name);
                return c != 0 ? c : a.id.compareTo(b.id);
            }
        });
        ReplayExportMod.LOGGER.info(list.size() + " players in the recording, read in " + (System.nanoTime() - started) / 1000000 + " ms");
        return list;
    }
}
