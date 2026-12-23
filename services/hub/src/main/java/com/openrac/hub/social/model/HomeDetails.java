package com.openrac.hub.social.model;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Extra columns, separate from the view so old readers still fit the account frame.
 * @param revision The home's revision.
 * @param outgoing Open friend requests.
 * @param devices The identity's devices.
 * @param activity What each friend is doing.
 * @param proofs The hash of each friendship's invitation, or legacy.
 * @param tag The clan tag.
 * @param carried The hub each friendship from another home was made at.
 */

public record HomeDetails(long revision, List<Person> outgoing, Set<String> devices, Map<String, Activity> activity,
                          Map<String, String> proofs, String tag, Map<String, String> carried) {}
