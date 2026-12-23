package com.openrac.server.game.ui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.UiPacket;
import com.openrac.server.Client;
import com.openrac.server.controllers.UiController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Clients on the real pipeline that ask for menu descriptions, and a host's folder to write them to.
 */

public abstract class MenuFixture {
    protected final List<Client> clients = new ArrayList<>();

    @TempDir
    protected Path directory;

    /**
     * Starts each test with no host files.
     */

    @BeforeEach
    public void clearDescriptions() {
        UiController.load(directory);
    }

    /**
     * Disconnects every client.
     */

    @AfterEach
    public void closeClients() {
        for (Client client : clients) client.channel.close();
    }

    /**
     * Connects a player and says hello.
     * @param name The display name.
     * @return The greeted client.
     */

    protected Client connect(String name) {
        Client client = new Client();

        clients.add(client);
        client.hello(name);

        return client;
    }

    /**
     * Asks for a family's description and reads the answer.
     * @param client The asking client.
     * @param family The game family.
     * @return The description's payload after the opcode: revision, then JSON.
     */

    protected static InputBuffer get(Client client, String family) {
        client.send(new UiPacket(Opcodes.Ui.GET, family));

        InputBuffer payload = client.receive(Packets.UI);

        Assertions.assertEquals(Opcodes.Ui.DESCRIPTION, Opcodes.Ui.get(payload.readUnsignedByte()));

        return payload;
    }

    /**
     * Writes a host's description file and reloads the directory.
     * @param stem The family or game it is for.
     * @param json The file's contents.
     * @throws IOException If the file cannot be written.
     */

    protected void write(String stem, String json) throws IOException {
        Files.writeString(directory.resolve(stem + ".json"), json, StandardCharsets.UTF_8);
        UiController.load(directory);
    }
}
