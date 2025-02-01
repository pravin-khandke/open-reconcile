package com.openreconcile.matching;

/** Starts a matching run for the payments of one import. */
public interface MatchRunner {
    MatchRunSummary runForImport(long importFileId);
}
