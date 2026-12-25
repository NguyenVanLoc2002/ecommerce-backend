package com.locnguyen.ecommerce.domains.shippingpolicy.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.ShippingPolicyModels.*;
import com.locnguyen.ecommerce.domains.shippingpolicy.repository.ShippingPolicyRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ShippingPolicyService {
    private static final int PAGE_SIZE = 20;

    private final ShippingPolicyRepository repository;
    private final ShippingPolicyAccess access;

    @Transactional(readOnly = true)
    public PublicPolicy published() {
        if (!access.publicationEnabled()) {
            throw new AppException(ErrorCode.NOT_FOUND);
        }
        return repository.findPublished(Instant.now())
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public Capabilities capabilities() {
        return access.capabilities();
    }

    @Transactional(readOnly = true)
    public Page list(int page) {
        access.requireRead();
        var items = repository.findPage(PAGE_SIZE + 1, (long) page * PAGE_SIZE);
        return new Page(firstPage(items), items.size() > PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public Policy get(long version) {
        access.requireRead();
        return load(version);
    }

    @Transactional(readOnly = true)
    public HistoryPage history(long version, int page) {
        access.requireRead();
        var items = repository.findHistory(version, PAGE_SIZE + 1, (long) page * PAGE_SIZE);
        return new HistoryPage(firstPage(items), items.size() > PAGE_SIZE);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MutationResult create(Draft input) {
        UUID actor = access.requireEdit();
        return recordChange(repository.insertDraft(input), actor, Instant.now());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MutationResult edit(long version, Edit input) {
        UUID actor = access.requireEdit();
        Draft draft = input.draft();
        requireUpdated(repository.updateDraft(version, input.revision(), draft));
        return recordChange(version, actor, Instant.now());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MutationResult publish(long version, int revision) {
        UUID actor = access.requirePublish();
        if (!access.publicationEnabled()) {
            throw new AppException(ErrorCode.CONFLICT, "Shipping policy publication is disabled");
        }
        if (!repository.lockDraftRevision(version, revision)) {
            requireUpdated(0);
        }
        UUID editor = repository.draftEditor(version, revision, true)
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "The draft revision has no verified editor. Reload the policy."));
        if (editor.equals(actor)) {
            throw new AppException(ErrorCode.FORBIDDEN, "The editor of this draft revision cannot publish it");
        }
        Instant now = Instant.now();
        requireUpdated(repository.publish(version, revision, now, actor));
        return recordChange(version, actor, now);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MutationResult archive(long version, int revision) {
        UUID actor = access.requirePublish();
        Instant now = Instant.now();
        requireUpdated(repository.archive(version, revision, now));
        return recordChange(version, actor, now);
    }

    private MutationResult recordChange(long version, UUID actor, Instant now) {
        repository.insertHistory(version, actor, now);
        if (access.canRead()) {
            return load(version);
        }
        return repository.findReceipt(version)
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    private Policy load(long version) {
        Policy policy = repository.find(version)
                .orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
        boolean canPublishRevision = policy.status() == Status.DRAFT
                && repository.draftEditor(version, policy.revision(), false)
                        .map(access::canPublishRevision).orElse(false);
        return new Policy(policy.version(), policy.revision(), policy.title(), policy.content(),
                policy.status(), policy.effectiveFrom(), policy.publishedAt(), policy.publishedBy(), canPublishRevision);
    }

    private static void requireUpdated(int count) {
        if (count != 1) {
            throw new AppException(ErrorCode.CONFLICT, "The policy status or revision changed. Reload the policy.");
        }
    }

    private static <T> List<T> firstPage(List<T> results) {
        return List.copyOf(results.subList(0, Math.min(PAGE_SIZE, results.size())));
    }
}
