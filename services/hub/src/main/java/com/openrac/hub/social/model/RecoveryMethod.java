package com.openrac.hub.social.model;

import com.openrac.hub.system.constants.RecoveryConstants;

/**
 * How a waiting recovery was authorized. The name is stored in the sealed home.
 */

public enum RecoveryMethod {
    UNKNOWN(-1), // An older journal may lack it.
    TRUSTEES(RecoveryConstants.QUORUM),
    PASSWORD(0);

    private final int approvals;

    /**
     * @param approvals How many friends it took.
     */

    RecoveryMethod(int approvals) {
        this.approvals = approvals;
    }

    /**
     * @return How many friends it took, without telling which.
     */

    public int getApprovals() {
        return approvals;
    }
}
