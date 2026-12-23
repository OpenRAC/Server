package com.openrac.api.model.message.moderation;

import com.openrac.api.model.message.MessageResponse;

/**
 * What staff just decided about a report.
 * @param status REPORT_ACCEPT or REPORT_DISMISS.
 */

public record ReportDecisionResponse(String status) implements MessageResponse {}
