package com.openreconcile.review;

import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewModels.EditRequest;
import com.openreconcile.review.ReviewModels.LinkRequest;
import com.openreconcile.review.ReviewModels.UnmatchedRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The review of payments: queue, detail, edit, link, unlink, approve, reopen and unmatched. Every change runs
 * in one transaction (a refusal rolls it back), writes audit rows and returns the new detail. See the helper
 * classes for the rules. Nothing here exports a payment or marks it EXPORTED.
 */
@Service
public class ReviewService {
    private final ReviewDetails details;
    private final ReviewEdits edits;
    private final ReviewLinks links;
    private final ReviewDecisions decisions;

    ReviewService(ReviewDetails details, ReviewEdits edits, ReviewLinks links, ReviewDecisions decisions) {
        this.details = details;
        this.edits = edits;
        this.links = links;
        this.decisions = decisions;
    }

    @Transactional(readOnly = true)
    public QueuePage queue(String status, Integer page, Integer size) {
        return details.queue(status, page, size);
    }

    @Transactional(readOnly = true)
    public PaymentDetail detail(long id) {
        return details.detail(id);
    }

    @Transactional
    public PaymentDetail edit(long id, EditRequest request, String actor) {
        edits.edit(id, request, actor);
        return details.detail(id);
    }

    @Transactional
    public PaymentDetail link(long id, LinkRequest request, String actor) {
        links.link(id, request, actor);
        return details.detail(id);
    }

    @Transactional
    public PaymentDetail unlink(long id, long invoiceId, Long version, String actor) {
        links.unlink(id, invoiceId, version, actor);
        return details.detail(id);
    }

    @Transactional
    public PaymentDetail approve(long id, ApproveRequest request, String actor) {
        decisions.approve(id, request, actor);
        return details.detail(id);
    }

    @Transactional
    public PaymentDetail reopen(long id, Long version, String actor) {
        decisions.reopen(id, version, actor);
        return details.detail(id);
    }

    @Transactional
    public PaymentDetail unmatched(long id, UnmatchedRequest request, String actor) {
        decisions.unmatched(id, request, actor);
        return details.detail(id);
    }
}
