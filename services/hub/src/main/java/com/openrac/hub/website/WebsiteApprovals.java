package com.openrac.hub.website;

import com.openrac.common.net.packets.model.web.WebReply;
import com.openrac.common.net.packets.model.web.WebRequest;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.auth.ServerKey;
import com.openrac.common.utils.auth.WebNetwork;
import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.WebsiteConstants;
import com.openrac.hub.utils.Nonces;
import com.openrac.hub.utils.Secrets;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser sign-ins the launcher approves: the website shows a code, a linked device signs for it,
 * and the browser that asked learns whose account it is. It only runs under the directory's lock.
 */

public final class WebsiteApprovals {
    private final ServerKey key;
    private final String networkKey;
    private final NameLog log;

    // Both indexes share the same lifetime and eviction order.
    private final LinkedHashMap<String, Approval> approvals = new LinkedHashMap<>(); // By code.
    private final Map<String, String> polls = new HashMap<>(); // Codes, by the digest of the browser's credential.

    /**
     * @param key The hub's identity, named in the text a device signs.
     * @param networkKey The key of the network digests the API sends.
     * @param log The directory's identities.
     */

    public WebsiteApprovals(ServerKey key, String networkKey, NameLog log) {
        this.key = key;
        this.networkKey = networkKey;
        this.log = log;
    }

    /**
     * Runs the browser's side of a sign-in.
     * @param request The operation, on the API's signed control channel.
     * @param now Epoch second.
     * @return Safe reply.
     */

    public WebReply handle(WebRequest request, long now) {
        return switch (request.operation()) {
            case START -> start(request.value(), request.proof(), now);
            case POLL -> poll(request.proof(), now);
            default -> throw Refusal.INVALID.create();
        };
    }

    /**
     * Opens a sign-in.
     * @param value The code, the browser's network digest and the website's origin.
     * @param poll The digest of the browser's credential.
     * @param now Epoch second.
     * @return Whether the code is open.
     */

    private WebReply start(String value, String poll, long now) {
        expire(now);
        String[] fields = value.split(":", 3);

        Refusal.INVALID.unless(fields.length == 3 && fields[0].matches("[A-Z2-7]{8}") && PlayerKeys.isValid(fields[1])
                && !fields[2].isBlank() && PlayerKeys.isValid(poll));
        String code = fields[0];

        Refusal.BUSY.unless(!approvals.containsKey(code) && !polls.containsKey(poll));

        // The oldest code makes room for a new one.
        if (approvals.size() >= WebsiteConstants.MAX_APPROVALS) removeFirst();

        String origin = HexFormat.of().formatHex(fields[2].getBytes(StandardCharsets.UTF_8));
        String message = String.join(":", WebsiteConstants.APPROVAL_DOMAIN, key.publicKey(), code, origin, Nonces.create());

        polls.put(poll, code);
        approvals.put(code, new Approval(message, poll, fields[1], now + WebsiteConstants.APPROVAL_SECONDS));

        return new WebReply("ok", 0);
    }

    /**
     * Answers the launcher: the text to sign, or whether its signature counts.
     * @param value The code, then the identity, device and signature of an approval.
     * @param now Epoch second.
     * @param address The launcher's own address, or null.
     * @return The text, or ok.
     */

    public String answer(String value, long now, InetAddress address) {
        String[] fields = value.split(":", -1);
        Approval approval = approvals.get(fields[0]);

        Refusal.EXPIRED.unless(approval != null && approval.expires > now && approval.device.isEmpty());

        // Recompute on answer so a changed network cannot reuse the display.
        boolean near = address != null && Secrets.matches(approval.network, WebNetwork.digest(networkKey, fields[0], address.getAddress()));
        String message = approval.message + (near ? ":near:" : ":far:") + approval.expires;

        // A manual code and a deep link request the same text.
        if (fields.length == 1) return message;

        Refusal.OWNER.unless(fields.length == 4 && PlayerKeys.verify(fields[2], message + ":" + fields[1] + ":" + fields[2], fields[3]));
        Profile account = log.find(fields[1]);

        // Only an active linked device may approve a browser session.
        Refusal.OWNER.unless(account.id() > 0 && account.root().equals(fields[1]) && account.devices().contains(fields[2]));
        approval.root = account.root();
        approval.device = fields[2];

        return "ok";
    }

    /**
     * Binds the approval to the browser that asked, including its origin and code.
     * @param proof The digest of the browser's credential.
     * @param now Epoch second.
     * @return Whether it is approved, and for whom.
     */

    private WebReply poll(String proof, long now) {
        expire(now);
        String code = polls.get(proof);

        // Unknown and expired codes look the same.
        if (code == null) return new WebReply("expired", 0);

        Approval approval = approvals.get(code);

        // Keep the code until the launcher approves.
        if (approval.device.isEmpty()) return new WebReply("pending", 0);

        approvals.remove(code);
        polls.remove(proof);
        Profile account = log.getProfile(approval.root);

        // Recovery or revocation can race a browser poll.
        if (account == null || !account.devices().contains(approval.device)) return new WebReply("expired", 0);

        return new WebReply("approved", account.id());
    }

    /**
     * @param now Epoch second.
     */

    private void expire(long now) {
        while (!approvals.isEmpty() && approvals.firstEntry().getValue().expires <= now) removeFirst();
    }

    /**
     * Forgets the oldest code.
     */

    private void removeFirst() {
        polls.remove(approvals.pollFirstEntry().getValue().poll);
    }

    /**
     * An open sign-in, with only a digest of the polling credential.
     */

    private static final class Approval {
        private final String message;
        private final String poll;
        private final String network;
        private final long expires;

        // Set by the device that approves.
        private String root = "";
        private String device = "";

        /**
         * @param message The text a device signs, without the network and deadline.
         * @param poll The digest of the browser's credential.
         * @param network The digest of the browser's network.
         * @param expires When the code stops working.
         */

        private Approval(String message, String poll, String network, long expires) {
            this.message = message;
            this.poll = poll;
            this.network = network;
            this.expires = expires;
        }
    }
}
