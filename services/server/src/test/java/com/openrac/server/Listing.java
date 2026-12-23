package com.openrac.server;

import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.PartyPacket;

import java.util.ArrayList;
import java.util.List;

/**
 * A party as one LIST entry shows it.
 * @param code The join code.
 * @param host The host's name.
 * @param members The member count.
 * @param maxSize The size limit.
 * @param description The description.
 */

public record Listing(String code, String host, int members, int maxSize, String description) {
    /**
     * Asks for the parties of the oldest family, as a client from before families does.
     * @param client The client.
     * @return The parties, in order.
     */

    public static List<Listing> request(Client client) {
        return request(client, new PartyPacket(Opcodes.Party.LIST));
    }

    /**
     * Asks for the parties of one family.
     * @param client The client.
     * @param family The family.
     * @return The parties, in order.
     */

    public static List<Listing> request(Client client, String family) {
        return request(client, new PartyPacket(Opcodes.Party.LIST, family));
    }

    /**
     * Sends a LIST and reads its answer whole.
     * @param client The client.
     * @param request The LIST.
     * @return The parties, in order.
     */

    private static List<Listing> request(Client client, PartyPacket request) {
        client.send(request);

        InputBuffer payload = client.receiveParty(Opcodes.Party.LIST);
        int count = payload.readUnsignedByte();
        List<Listing> listed = new ArrayList<>();

        for (int i = 0; i < count; i++)
            listed.add(new Listing(payload.readString(), payload.readString(), payload.readUnsignedByte(), payload.readUnsignedByte(), payload.readString()));

        Assertions.assertEquals(0, payload.size());

        return listed;
    }

    /**
     * @param listed Parties as listed.
     * @return Their codes, in order.
     */

    public static List<String> getCodes(List<Listing> listed) {
        return listed.stream().map(Listing::code).toList();
    }
}
