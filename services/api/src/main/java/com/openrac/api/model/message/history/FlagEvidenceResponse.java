package com.openrac.api.model.message.history;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.Unwrapped;
import com.openrac.common.model.fairplay.Evidence;
import com.openrac.common.model.fairplay.Trust;

import java.util.List;

/**
 * A fair play flag with everything recorded about it.
 * @param flag The flag.
 * @param observation What the check recorded, absent for an integrity round.
 * @param checks The checks it failed.
 * @param samples The moments before it.
 * @param trust What is known of the player on that server, absent for a guest.
 * @param score The same as one number.
 * @param signedResult Proof the player was in the match, absent without one.
 */

public record FlagEvidenceResponse(@Unwrapped FlagResponse flag, @Unwrapped ObservationResponse observation, List<String> checks,
                                   List<Evidence.Sample> samples, Trust trust, Integer score, SignedParticipationResponse signedResult)
        implements MessageResponse {}
