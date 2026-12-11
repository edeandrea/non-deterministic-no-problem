package org.parasol.intake.review.rest;

import tools.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * A claim's new sentiment, returned by {@code POST /api/db/claims/{id}/sentiment}. It's already stored on the
 * claim.
 *
 * @param sentiment the claimant's sentiment
 */
@JsonNaming(SnakeCaseStrategy.class)
public record SentimentAssessment(String sentiment) {
}
