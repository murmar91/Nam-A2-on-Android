package org.nama2.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class EngineQueueTest {
    @Test
    fun commandsRunOneAtATimeInOrderOnOneThread() {
        val q = EngineQueue()
        val log = java.util.Collections.synchronizedList(ArrayList<String>())
        val threads = java.util.Collections.synchronizedSet(HashSet<String>())
        val done = CountDownLatch(20)
        for (i in 0 until 20) q.submit("c$i", op = {
            threads += Thread.currentThread().name
            log += "in$i"; if (i % 5 == 0) Thread.sleep(3); log += "out$i"
        }) { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals((0 until 20).flatMap { listOf("in$it", "out$it") }, log) // mai sovrapposti, in ordine
        assertEquals(setOf("engine-cmd"), threads)
    }

    @Test
    fun resultAndErrorsAreDelivered() {
        val q = EngineQueue()
        val ok = AtomicReference<Result<Int>>(); val bad = AtomicReference<Result<Int>>()
        val l = CountDownLatch(2)
        q.submit("ok", op = { 42 }) { ok.set(it); l.countDown() }
        q.submit<Int>("bad", op = { error("boom") }) { bad.set(it); l.countDown() }
        assertTrue(l.await(5, TimeUnit.SECONDS))
        assertEquals(42, ok.get().getOrNull())
        assertEquals("boom", bad.get().exceptionOrNull()?.message)
        // un comando che fallisce non ferma la coda
        val after = CountDownLatch(1)
        q.submit("dopo", op = { 1 }) { after.countDown() }
        assertTrue(after.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun onceKeyDropsDuplicatesWaitingInLine() {
        val q = EngineQueue()
        val gate = CountDownLatch(1); val started = CountDownLatch(1)
        val runs = java.util.concurrent.atomic.AtomicInteger()
        q.submit("blocco", op = { started.countDown(); gate.await(5, TimeUnit.SECONDS) })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        assertTrue(q.submit("buffer", "bursts", { runs.incrementAndGet() }))
        assertFalse(q.submit("buffer", "bursts", { runs.incrementAndGet() })) // già in coda: scartato
        assertFalse(q.submit("buffer", "bursts", { runs.incrementAndGet() }))
        val snap = q.snapshot()
        assertEquals("blocco", snap.current); assertEquals(listOf("buffer"), snap.queued)
        val fin = CountDownLatch(1)
        gate.countDown()
        q.submit("fine", op = { }) { fin.countDown() }
        assertTrue(fin.await(5, TimeUnit.SECONDS))
        assertEquals(1, runs.get())
        // dopo che è partito, un nuovo comando con la stessa chiave si accoda di nuovo
        assertTrue(q.submit("buffer", "bursts", { runs.incrementAndGet() }))
    }

    @Test
    fun aSlowCommandDoesNotBlockTheCaller() {
        val q = EngineQueue()
        val gate = CountDownLatch(1)
        val t0 = System.nanoTime()
        q.submit("lento", op = { gate.await(5, TimeUnit.SECONDS) })
        q.submit("altro", op = { })
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 500) // submit ritorna subito
        assertFalse(q.isIdle)
        gate.countDown()
        val t1 = System.currentTimeMillis()
        while (!q.isIdle && System.currentTimeMillis() - t1 < 5000) Thread.sleep(2)
        assertTrue(q.isIdle)
    }

    @Test
    fun deliverRunsWhereTheAppWantsIt() {
        val where = AtomicReference<String>()
        val q = EngineQueue(deliver = { r -> Thread(r, "main-finta").also { it.start() }.join() })
        val l = CountDownLatch(1)
        q.submit("x", op = { 1 }) { where.set(Thread.currentThread().name); l.countDown() }
        assertTrue(l.await(5, TimeUnit.SECONDS))
        assertEquals("main-finta", where.get())
    }
}
