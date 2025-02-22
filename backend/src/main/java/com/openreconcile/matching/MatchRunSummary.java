package com.openreconcile.matching;

/**
 * What one run of the {@link MatchingJob} did.
 *
 * @param examined   payments looked at
 * @param proposed   payments that got a proposal (a MULTI_PAYMENT proposal counts once for the payment looked at)
 * @param noProposal payments with nothing plausible, left NEW so a later run can try again
 * @param skipped    payments that changed under the job (no longer NEW, or taken by another proposal)
 * @param failed     payments that threw an error, logged with the payment id
 * @param refreshed  stale proposals removed at the start of the run
 * @param refused    true when another run was already going and this one did nothing
 * @param stoppedEarly true when the wall-clock cap of the run ended it before all payments were looked at
 */
public record MatchRunSummary(int examined, int proposed, int noProposal, int skipped, int failed, int refreshed,
                              boolean refused, boolean stoppedEarly) {
    static MatchRunSummary refusedRun() {
        return new MatchRunSummary(0, 0, 0, 0, 0, 0, true, false);
    }
}
