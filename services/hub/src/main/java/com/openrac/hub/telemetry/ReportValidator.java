package com.openrac.hub.telemetry;

import com.openrac.common.net.packets.model.events.CompletedMatch;
import com.openrac.common.net.packets.model.events.EventKind;
import com.openrac.common.net.packets.model.events.MatchParticipant;
import com.openrac.common.net.packets.model.events.ServerEvent;
import com.openrac.common.net.packets.model.moderation.GameAction;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.net.packets.model.servers.ServerMember;
import com.openrac.common.net.packets.model.servers.ServerReport;
import com.openrac.common.net.packets.model.servers.ServerRoom;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.system.constants.TelemetryConstants;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Bounds everything a game server reports before anybody reads it, independently of how small the
 * compressed message was.
 */

public final class ReportValidator {
    private static final List<String> DECISIONS = List.of("OK", "DENIED");
    private static final List<String> INTEGRITY_RESULTS = List.of("PASS", "MISSING", "MISMATCH", "TIE");

    private ReportValidator() {}

    /**
     * Refuses a report any part of which is out of bounds.
     * @param report One heartbeat.
     */

    public static void validate(ServerReport report) {
        require(report.rooms().size() <= TelemetryConstants.MAX_ROOMS && report.sessions().size() <= TelemetryConstants.MAX_MEMBERS
                && report.events().size() <= TelemetryConstants.MAX_EVENTS && report.flags().size() <= TelemetryConstants.MAX_FLAGS
                && report.uptime() >= 0 && Double.isFinite(report.load()));

        report.rooms().forEach(ReportValidator::validate);
        report.sessions().forEach(ReportValidator::validate);
        report.events().forEach(ReportValidator::validateEvent);
        report.flags().forEach(ReportValidator::validateFlag);
    }

    /**
     * @param room One open room.
     */

    private static void validate(ServerRoom room) {
        require(room.code().matches(TelemetryConstants.ROOM_PATTERN) && room.state() != null && room.game().matches(TelemetryConstants.GAME_PATTERN)
                && room.description().length() <= TelemetryConstants.MAX_DESCRIPTION_LENGTH
                && room.advert().length() <= TelemetryConstants.MAX_ADVERT_LENGTH
                && room.capacity() >= 1 && room.capacity() <= TelemetryConstants.MAX_PLAYERS);
    }

    /**
     * @param member One connected player.
     */

    private static void validate(ServerMember member) {
        require(member.session() >= 1 && member.account() >= 0 && member.disc() != null
                && member.sends() >= 0 && member.received() >= 0 && member.udpSends() >= 0 && member.tcpFallback() >= 0);
        require(isShort(member.name()) && isShort(member.ip()) && isShort(member.version()) && isShort(member.modSet()) && isShort(member.playerKey())
                && member.build().length() <= TelemetryConstants.MAX_BUILD_LENGTH && member.room().length() <= TelemetryConstants.MAX_ROOM_LENGTH
                && member.integrity().length() <= TelemetryConstants.MAX_INTEGRITY_LENGTH && member.drops().size() <= TelemetryConstants.MAX_COUNTERS);

        member.drops().forEach((reason, count) -> require(reason.matches(TelemetryConstants.REASON_PATTERN) && count >= 0));
    }

    /**
     * @param event Something that happened on the server.
     */

    private static void validateEvent(ServerEvent event) {
        // A region cannot manufacture an administrator's audit trail.
        require(event.type() != null && event.evidence() == null && event.type() != EventKind.ADMIN_ACTION && event.type() != EventKind.SUSPICIOUS
                && event.reason().matches(TelemetryConstants.REASON_PATTERN) && event.channel().matches(TelemetryConstants.CHANNEL_PATTERN)
                && event.count() > 0 && event.count() <= Integer.MAX_VALUE && event.room().length() <= TelemetryConstants.MAX_ROOM_LENGTH);

        // Only a challenge round may be displayed as a server integrity observation.
        if (event.type() == EventKind.INTEGRITY)
            require(event.round() > 0 && event.count() == 1 && event.channel().isEmpty() && INTEGRITY_RESULTS.contains(event.reason()));

        // Most events have no match attached.
        if (event.match() != null) validateMatch(event);
    }

    /**
     * @param event An event with a completed match.
     */

    private static void validateMatch(ServerEvent event) {
        CompletedMatch match = event.match();

        require(event.type() == EventKind.ROOM && event.reason().equals("COMPLETED") && match.players().size() <= TelemetryConstants.MAX_PLAYERS
                && match.durationMillis() >= 0 && match.durationMillis() <= TelemetryConstants.MAX_MATCH_MS
                && match.game().matches(TelemetryConstants.GAME_PATTERN));

        for (MatchParticipant player : match.players()) require(player.account() >= 0 && isShort(player.name()));
    }

    /**
     * A separate optional field keeps old hubs from processing claims as server observations.
     * @param flag A fair-play observation.
     */

    private static void validateFlag(ServerEvent flag) {
        require(flag != null && flag.room() != null && flag.type() == EventKind.SUSPICIOUS && flag.match() == null && flag.evidence() != null
                && flag.count() == 1 && flag.round() == 0 && flag.account() >= 0 && flag.room().matches(TelemetryConstants.ROOM_PATTERN));

        // Nobody reports itself, and the attachment must fit the claim.
        require((flag.account() == 0 || flag.account() != flag.evidence().reporter())
                && flag.reason() != null && flag.evidence().matches(flag.channel(), flag.reason(), flag.session()));
    }

    /**
     * Bounds a moderation decision made in a game.
     * @param action The decision.
     */

    public static void validate(GameAction action) {
        require(action.operation() != null && action.session() >= 1 && action.actor() >= 0 && action.target() >= 0
                && action.role() != null && action.targetRole() != null && action.member() > 0);
        require(action.id().matches(TelemetryConstants.SUBMISSION_ID_PATTERN) && action.subject().length() <= TelemetryConstants.MAX_SUBJECT_LENGTH
                && action.room().matches(TelemetryConstants.SUBMISSION_ROOM_PATTERN) && DECISIONS.contains(action.decision()));
        require(!action.reason().isBlank() && action.reason().getBytes(StandardCharsets.UTF_8).length <= SanctionConstants.ACTION_REASON_BYTES
                && action.reason().chars().noneMatch(Character::isISOControl) && action.evidence().size() <= SanctionConstants.MAX_EVIDENCE);

        for (ReportEvidence evidence : action.evidence())
            require(PlayerKeys.isValid(evidence.digest()) && evidence.record().length() <= TelemetryConstants.MAX_RECORD_LENGTH);
    }

    /**
     * @param text One of a member's text fields.
     * @return Whether it fits.
     */

    private static boolean isShort(String text) {
        return text.length() <= TelemetryConstants.MAX_FIELD_LENGTH;
    }

    /**
     * Closes the link of a server that breaks a rule, like any other malformed frame.
     * @param valid Whether the rule holds.
     */

    private static void require(boolean valid) {
        if (!valid) throw new BufferUnderflowException();
    }
}
