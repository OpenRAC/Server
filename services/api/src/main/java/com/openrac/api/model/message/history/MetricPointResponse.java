package com.openrac.api.model.message.history;

/**
 * One point of a chart.
 * @param time The start of its stretch of time.
 * @param group The group's code.
 * @param value The total, average or peak, as the metric defines it.
 * @param samples What went into it.
 * @param groupName The group's name, absent when the code is already a word.
 */

public record MetricPointResponse(String time, String group, double value, long samples, String groupName) {}
