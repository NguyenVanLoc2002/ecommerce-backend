package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.common.config.PrivateAssetWorkers;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AssetWorkerConcurrencyTest {
    @Test
    void overlappingPosterPollsAreBoundedAndShutdownInterruptsBothWorkers() throws Exception {
        var entered = new CountDownLatch(2);
        var interrupted = new CountDownLatch(2);
        var posters = mock(ReviewVideoPosters.class);
        doAnswer(invocation -> {
            entered.countDown();
            try {
                new CountDownLatch(1).await(10, TimeUnit.SECONDS);
            } catch (InterruptedException expected) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return null;
        }).when(posters).generateNext();
        var workers = new AssetMaintenance(null, null, null, null, posters, new PrivateAssetWorkers(1, 1, 2));
        workers.start();
        try {
            workers.pollPosters();
            workers.pollPosters();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            workers.pollPosters();
        } finally {
            workers.stop();
        }
        assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
        workers.pollPosters();
        verify(posters, times(2)).generateNext();
    }
}
