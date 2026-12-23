package com.openrac.api.service.network;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.api.model.LiveFeed;
import com.openrac.api.net.netty.EventStream;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;

/**
 * When traffic is measured, and who sees it.
 */

@DisplayName("Traffic sampling")
class TrafficServiceTests {
    private final EventStream stream = new EventStream((token, chat) -> true);
    private final TrafficService traffic = new TrafficService(stream, new NetworkService());
    private final EmbeddedChannel overview = new EmbeddedChannel();
    private final EmbeddedChannel messages = new EmbeddedChannel();
    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
    private final CountDownLatch resume = new CountDownLatch(1);

    @BeforeEach
    void occupyWorker() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        executor.setRemoveOnCancelPolicy(true);
        // Hold the worker so the queue count is deterministic.
        executor.submit(() -> {
            started.countDown();
            resume.await();
            return null;
        });
        started.await();
    }

    @AfterEach
    void release() {
        traffic.stop();
        resume.countDown();
        overview.finishAndReleaseAll();
        messages.finishAndReleaseAll();
        executor.close();
    }

    @Test
    @DisplayName("Tabs share one sampler and only opted-in channels receive live chat")
    void testStreamLifetime() {
        traffic.start(executor, null, false);
        Assertions.assertEquals(0, executor.getQueue().size());
        stream.subscribe(overview, "viewer", false);
        stream.subscribe(messages, "operator", true);
        Assertions.assertEquals(1, executor.getQueue().size());

        stream.publishChat(new LiveFeed.Line("Player", "", 0, "<b>hello</b>"));
        Assertions.assertEquals(1, overview.outboundMessages().size());
        Assertions.assertEquals(2, messages.outboundMessages().size());

        messages.finishAndReleaseAll();
        Assertions.assertFalse(stream.isChatWatched());
        Assertions.assertEquals(1, executor.getQueue().size());
        overview.finishAndReleaseAll();
        Assertions.assertEquals(0, executor.getQueue().size());
        Assertions.assertFalse(stream.isWatched());
    }
}
