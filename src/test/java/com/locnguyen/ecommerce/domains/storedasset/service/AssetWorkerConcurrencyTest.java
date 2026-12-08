package com.locnguyen.ecommerce.domains.storedasset.service;

import com.locnguyen.ecommerce.common.config.PrivateAssetWorkers;
import com.locnguyen.ecommerce.domains.storedasset.repository.StoredAssetRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AssetWorkerConcurrencyTest {
    @ParameterizedTest
    @ValueSource(strings = {"scan", "poster"})
    void overlappingDueListsSkipLocalAttemptUntilItReleasesClaim(String kind) throws Exception {
        var id = UUID.randomUUID();
        var assets = mock(StoredAssetRepository.class);
        var next = UUID.randomUUID();
        when(assets.scansDue(any(), any())).thenAnswer(call ->
                call.<org.springframework.data.domain.Pageable>getArgument(1).getPageSize() > 4 ? List.of(id, next) : List.of(id));
        when(assets.postersDue(any(), any(), any(), any())).thenAnswer(call ->
                call.<org.springframework.data.domain.Pageable>getArgument(3).getPageSize() > 2 ? List.of(id, next) : List.of(id));
        var transactions = mock(TransactionTemplate.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(transactions.execute(any())).thenAnswer(call -> {
            if (entered.getCount() > 0) {
                entered.countDown();
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            }
            var callback = call.<org.springframework.transaction.support.TransactionCallback<?>>getArgument(0);
            return callback.doInTransaction(null);
        });
        var posters = new ReviewVideoPosters(assets, null, transactions);
        var workers = new AssetMaintenance(assets, null, null, transactions, posters, new PrivateAssetWorkers(2, 1, 2));
        Runnable poll = kind.equals("scan") ? workers::scanNext : posters::generateNext;
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(poll);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            poll.run();
            verify(transactions, times(2)).execute(any());
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            poll.run();
            verify(transactions, times(3)).execute(any());
            verify(assets, times(2)).lock(id);
            verify(assets).lock(next);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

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
