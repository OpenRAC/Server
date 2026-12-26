package com.openrac.server.game.party;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.values.VoicePolicy;
import com.openrac.server.game.campaign.CampaignAdvert;
import com.openrac.server.game.campaign.CampaignRelay;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.rac3.Rac3Advert;
import com.openrac.server.game.rac4.Rac4Advert;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * What a party's creator asked for and what its host lists it with. The policy is set once, before
 * anybody else can see the party. The revision moves under the membership lock and tells a client
 * whether the party it read about has changed. The advert and the size it allows are replaced by
 * the host while others read them.
 */

public final class PartySettings {
    private static final AtomicInteger revisions = new AtomicInteger();

    private final int size;
    private final String family;

    private final PartyMap map = new PartyMap();

    private PartyPolicy policy = PartyPolicy.open;
    private boolean versioned;
    private boolean extended;
    private int revision = revisions.incrementAndGet();

    private volatile byte[] advert = new byte[0];
    private volatile int admissionSize;

    /**
     * @param size The game slots the party holds.
     * @param family Its game family, whose adverts can name a smaller size.
     */

    PartySettings(int size, String family) {
        this.size = size;
        this.family = family;
        this.admissionSize = size;
    }

    /**
     * Gives the party the policy of a versioned request.
     * @param policy Who may join, and how.
     * @param extended Whether the creator's client also set the ping, voice and idle rules.
     */

    public void apply(PartyPolicy policy, boolean extended) {
        this.versioned = true;
        this.extended = extended;
        this.policy = policy;
    }

    /**
     * Marks everything clients read about the party as out of date.
     */

    public void revise() {
        revision = revisions.incrementAndGet();
    }

    /**
     * @param advert A host's advert.
     * @return How many players it lets in, none when it is broken.
     */

    private int readLimit(byte[] advert) {
        // Its rooms are Deadlocked's too, with an advert of their own.
        if (isCampaign()) return CampaignAdvert.limit(advert, size);

        return switch (OnlineGame.get(family)) {
            case UP_YOUR_ARSENAL -> Rac3Advert.limit(advert, size);
            case DEADLOCKED -> Rac4Advert.limit(advert, size);
            // Any other game's bytes are its own business.
            case null -> size;
        };
    }

    /**
     * @return Whether it plays Deadlocked's campaign, which newcomers may enter at any time.
     */

    public boolean isCampaign() {
        return CampaignRelay.isCampaign(family);
    }

    /**
     * @param card A player's card.
     * @return Whether its declared device and controller satisfy the policy.
     */

    public boolean allows(PlayerCard card) {
        return policy.allows(card);
    }

    /**
     * @return Whether the party was opened with a policy.
     */

    public boolean isVersioned() {
        return versioned;
    }

    /**
     * @return Whether the creator's client set the ping, voice and idle rules.
     */

    public boolean isExtended() {
        return extended;
    }

    /**
     * @return Who may join, and how.
     */

    public PartyPolicy getPolicy() {
        return policy;
    }

    /**
     * @return The voice the creator chose, or the game's own for older clients.
     */

    public VoicePolicy getVoicePolicy() {
        return extended ? policy.voice() : VoicePolicy.NORMAL;
    }

    /**
     * @return The number of the party's current settings.
     */

    public int getRevision() {
        return revision;
    }

    /**
     * @return The custom map the party plays, if any.
     */

    public PartyMap getMap() {
        return map;
    }

    /**
     * @return The bytes the host lists the party with, empty for none.
     */

    public byte[] getAdvert() {
        return advert;
    }

    /**
     * @return How many players may join, which the advert can put below the party's size.
     */

    public int getAdmissionSize() {
        return admissionSize;
    }

    /**
     * Replaces the bytes the party is listed with.
     * @param advert The host's bytes, already within the limit.
     */

    public void setAdvert(byte[] advert) {
        // Without an advert only the own size limits it.
        admissionSize = advert.length == 0 ? size : readLimit(advert);
        this.advert = advert;
    }
}
