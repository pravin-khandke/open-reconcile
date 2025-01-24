-- A proposal can no longer take its allocations with it. Allocations of a proposal that a reviewer has
-- confirmed must survive, so deleting a proposal that still has allocations is refused. The job deletes the
-- PROPOSED allocations of a stale proposal explicitly, in the same transaction, before the proposal.
ALTER TABLE allocation DROP CONSTRAINT allocation_proposal_id_fkey;
ALTER TABLE allocation ADD CONSTRAINT allocation_proposal_id_fkey
    FOREIGN KEY (proposal_id) REFERENCES proposal (id) ON DELETE RESTRICT;
