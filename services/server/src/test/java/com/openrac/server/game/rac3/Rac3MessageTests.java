package com.openrac.server.game.rac3;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Decodes the recorded console sends, whole, cut short and with every bit flipped.
 */

@DisplayName("Rac3 Message")
class Rac3MessageTests {
    private final Session sender = new Session(new EmbeddedChannel(), "host", false, true, true);

    /**
     * Releases the embedded channel.
     */

    @AfterEach
    void finish() {
        ((EmbeddedChannel) sender.getChannel()).finishAndReleaseAll();
    }

    @Test
    @DisplayName("Mutated corpus sends decode to the recorded counts")
    public void testRelayCorpus() throws IOException {
        int accepted = 0;
        int total = 0;
        int seeds = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(getClass().getResourceAsStream("/rac3-relays.tsv"), StandardCharsets.US_ASCII))) {
            String line;

            while ((line = reader.readLine()) != null) {
                String[] fields = line.split("\t");
                byte[] data = HexFormat.of().parseHex(fields[2]);
                Assertions.assertEquals(fields[0].equals("1"), Rac3Message.decode(data, 8) != null, fields[1]);
                seeds++;

                for (int i = 0; i < data.length; i++) {
                    byte[] cut = Arrays.copyOf(data, i);
                    new RelayFrame(sender, cut);
                    // Count every truncation the decoder accepts.
                    if (Rac3Message.decode(cut, 8) != null) accepted++;
                    total++;

                    for (int bit = 1; bit < 256; bit <<= 1) {
                        data[i] ^= (byte) bit;
                        // Count every single bit flip the decoder accepts.
                        if (Rac3Message.decode(data, 8) != null) accepted++;
                        data[i] ^= (byte) bit;
                        total++;
                    }
                }
            }
        }

        Assertions.assertEquals(148, seeds);
        Assertions.assertEquals(237483, total);
        Assertions.assertEquals(188866, accepted);
    }
}
