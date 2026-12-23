package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.ClanChallenge;
import com.openrac.hub.social.model.SocialAction;
import com.openrac.hub.social.model.SocialCommand;
import com.openrac.hub.system.constants.ClanConstants;

import java.util.Map;

/**
 * Challenges between clan leaders, one per pair. The game retains only a signed 32-bit ticket, so an
 * ambiguous one is refused on either side of the transaction.
 */

final class ClanChallenges {
    private final Clans clans;

    /**
     * @param clans The clans that can be challenged.
     */

    ClanChallenges(Clans clans) {
        this.clans = clans;
    }

    /**
     * Challenges another clan.
     * @param command The signed command, naming the clan's number.
     * @param own The challenging leader's home.
     * @param transaction The homes being changed.
     * @param now Epoch second.
     */

    void send(SocialCommand command, HomeState own, HomeTransaction transaction, long now) {
        long id = readNumber(command);

        removeExpired(own, now);
        String peer = clans.find(id).leader();

        Refusal.OWNER.unless(!peer.equals(command.root()) && !own.getBlocks().contains(peer));
        HomeState other = transaction.edit(peer);

        Refusal.OWNER.unless(!other.getBlocks().contains(command.root()));
        removeExpired(other, now);
        Refusal.QUOTA.unless(!own.getChallenges().containsKey(peer) && own.getChallenges().size() < ClanConstants.MAX_CHALLENGES
                && other.getChallenges().size() < ClanConstants.MAX_CHALLENGES);

        int ticket = createTicket(command);

        Refusal.LINKED.unless(!hasTicket(own, ticket) && !hasTicket(other, ticket));
        ClanChallenge challenge = new ClanChallenge(ticket, own.getClan().id(), id, false, now + ClanConstants.CHALLENGE_SECONDS);

        own.getChallenges().put(peer, challenge);
        other.getChallenges().put(command.root(), challenge);
        transaction.takeInvitationSlot(own);
    }

    /**
     * Agrees to a challenge, declines it, or takes it back.
     * @param command The signed command, naming the ticket.
     * @param own The leader's home.
     * @param transaction The homes being changed.
     * @param now Epoch second.
     */

    void answer(SocialCommand command, HomeState own, HomeTransaction transaction, long now) {
        long ticket = readNumber(command);

        removeExpired(own, now);
        String peer = own.getChallenges().entrySet().stream().filter(entry -> entry.getValue().id() == ticket).map(Map.Entry::getKey)
                .findFirst().orElseThrow(Refusal.MISSING::create);
        ClanChallenge challenge = own.getChallenges().remove(peer);
        HomeState other = transaction.edit(peer);

        Refusal.STALE.unless(challenge.equals(other.getChallenges().remove(command.root())));

        // Only the challenger takes it back, even once it is agreed.
        if (command.action() == SocialAction.CANCEL_MATCH) {
            Refusal.OWNER.unless(challenge.from() == own.getClan().id());
            return;
        }

        Refusal.OWNER.unless(challenge.to() == own.getClan().id() && !challenge.accepted());

        // A declined challenge is gone from both sides.
        if (command.action() == SocialAction.DECLINE) return;

        own.getChallenges().put(peer, challenge.accept());
        other.getChallenges().put(command.root(), challenge.accept());
    }

    /**
     * @param command The signed command.
     * @return The clan's number or the ticket it names.
     */

    private static long readNumber(SocialCommand command) {
        Refusal.INVALID.unless(command.value().matches("[1-9][0-9]{0,9}"));

        return Long.parseLong(command.value());
    }

    /**
     * @param command The signed challenge.
     * @return A positive number from its hash.
     */

    private static int createTicket(SocialCommand command) {
        return 1 + Integer.parseInt(PlayerKeys.hash(command.signed()).substring(0, 7), 16);
    }

    /**
     * @param state A leader's home.
     * @param now Epoch second.
     */

    private static void removeExpired(HomeState state, long now) {
        state.getChallenges().values().removeIf(challenge -> challenge.expires() <= now);
    }

    /**
     * @param state A leader's home.
     * @param ticket A ticket.
     * @return Whether one of its challenges has it.
     */

    private static boolean hasTicket(HomeState state, int ticket) {
        return state.getChallenges().values().stream().anyMatch(challenge -> challenge.id() == ticket);
    }
}
