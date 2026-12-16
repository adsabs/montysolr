package org.apache.solr.handler.batch;

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.params.ModifiableSolrParams;

public class TestBatchQueueTransitions extends LuceneTestCase {
    private final BatchProvider provider = new BatchProviderFindWordGroups();

    public void testDuplicateSubmissionDoesNotChangeThePendingWorkOrJobCompletion() {
        var queue = new BatchHandlerRequestQueue();
        var first = request("nightly", "first");
        var second = request("nightly", "second");
        assertNull(queue.getNext());
        assertNull(queue.pop());
        queue.registerNewBatch(provider, first);
        queue.registerNewBatch(provider, first);
        queue.registerNewBatch(provider, second);

        assertEquals(2, queue.getTotalQueueSize());
        assertEquals(2, queue.getTbdQueueSize());
        assertEquals(0, queue.getTotalFinishedSize());
        assertEquals("first", queue.getNext().getReqParams().get("part"));
        assertEquals(2, queue.getTbdQueueSize());
        BatchHandlerRequestData popped = queue.pop();
        assertEquals("first", popped.getReqParams().get("part"));
        queue.registerFinishedBatch(popped);
        assertTrue(queue.isJobidRunning("nightly"));
        assertFalse(queue.isJobidFinished("nightly"));

        popped = queue.pop();
        assertEquals("second", popped.getReqParams().get("part"));
        queue.registerFinishedBatch(popped);
        assertTrue(queue.isJobidFinished("nightly"));
        assertEquals(2, queue.getTotalFinishedSize());
        assertNull(queue.pop());
        assertFalse(queue.hasMore());
    }

    public void testRetryRemainsOneUnfinishedJobAndResumesAfterStop() {
        var queue = new BatchHandlerRequestQueue();
        queue.registerNewBatch(provider, request("retry", "slice"));
        BatchHandlerRequestData work = queue.pop();
        queue.stop();
        assertTrue(queue.isStopped());
        queue.reInsert(work);
        queue.reInsert(work);

        assertFalse(queue.hasMore());
        assertTrue(queue.isJobidRunning("retry"));
        assertEquals(1, queue.getTbdQueueSize());
        assertEquals(2, queue.getTotalQueueSize());
        queue.start();
        assertTrue(queue.hasMore());
        assertSame(work, queue.pop());
        queue.registerFinishedBatch(work);
        assertTrue(queue.isJobidFinished("retry"));
        assertEquals(2, queue.getTotalFinishedSize());
    }

    public void testFailureKeepsItsMessageAndRejectsAnotherSubmissionForThatJob() {
        var queue = new BatchHandlerRequestQueue();
        fail(queue, "broken", "input index unavailable");
        queue.registerNewBatch(provider, request("independent", "live"));

        assertTrue(queue.isJobidFailed("broken"));
        assertFalse(queue.isJobidFailed("independent"));
        assertEquals("input index unavailable", queue.getErrorMessage("broken"));
        assertEquals("No message for jobid: independent", queue.getErrorMessage("independent"));
        var rejected =
                expectThrows(
                        SolrException.class,
                        () ->
                                queue.registerNewBatch(
                                        provider, request("broken", "different-part")));
        assertEquals(400, rejected.code());
        assertEquals(1, queue.getFailedQueueSize());
        assertEquals("independent", queue.pop().getReqParams().get("jobid"));
    }

    public void testQueueDetailsLimitEachStatusWithoutDrainingEntries() {
        var queue = new BatchHandlerRequestQueue();
        fail(queue, "failed-first", "first failure reason");
        fail(queue, "failed-second", "second failure reason");
        queue.registerNewBatch(provider, request("pending-first", "one"));
        queue.registerNewBatch(provider, request("pending-second", "two"));

        var failures = queue.getQueueDetails(1, 0);
        assertEquals(1, failures.size());
        assertTrue(failures.toString(), failures.getFirst().contains("first failure reason"));
        var pending = queue.getQueueDetails(2, 1);
        assertEquals(2, pending.size());
        assertTrue(pending.toString(), pending.getFirst().contains("pending-first"));
        assertTrue(pending.toString(), pending.getLast().contains("pending-second"));
        assertEquals(2, queue.getFailedQueueSize());
        assertEquals(2, queue.getTbdQueueSize());
        assertEquals("pending-first", queue.getNext().getReqParams().get("jobid"));
    }

    public void testResetEmptiesBothQueuesAndStartsNewWorkAccountingAtZero() {
        var queue = new BatchHandlerRequestQueue();
        fail(queue, "old-failure", "previous error");
        queue.registerNewBatch(provider, request("old-pending", "old"));
        queue.reset();

        assertNull(queue.getNext());
        assertEquals(0, queue.getTbdQueueSize());
        assertEquals(0, queue.getFailedQueueSize());
        assertEquals(0, queue.getTotalQueueSize());
        assertEquals(0, queue.getTotalFinishedSize());
        assertTrue(queue.getQueueDetails(3, 0).isEmpty());
        queue.registerNewBatch(provider, request("new-job", "new"));
        assertEquals(1, queue.getTotalQueueSize());
        assertEquals("new-job", queue.pop().getReqParams().get("jobid"));
        assertEquals(1, queue.getTotalFinishedSize());
    }

    private void fail(BatchHandlerRequestQueue queue, String id, String reason) {
        queue.registerNewBatch(provider, request(id, "first"));
        BatchHandlerRequestData failure = queue.pop();
        failure.setMsg(reason);
        queue.registerFailedBatch(provider, failure);
    }

    private static ModifiableSolrParams request(String jobId, String part) {
        return new ModifiableSolrParams().set("jobid", jobId).set("part", part);
    }
}
