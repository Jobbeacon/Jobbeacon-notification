package com.jobbeacon.notification.delivery.email;

/**
 * One job card of the job match digest email, ready to lay out.
 *
 * @param link     the job's page, or null when the job has neither a url nor an id
 * @param logoUrl  the company logo, or null to show the company's initial instead
 * @param initial  first letter of the company (or job) name, for the logo placeholder
 * @param location the job's locations joined, or null when unknown
 */
public record DigestJobCard(
    String title,
    String company,
    String link,
    String logoUrl,
    String initial,
    String salary,
    String location
) {
}
