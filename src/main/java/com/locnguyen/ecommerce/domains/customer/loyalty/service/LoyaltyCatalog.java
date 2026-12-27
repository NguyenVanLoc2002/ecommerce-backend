package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import static com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyCommands.reject;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyAccess.Permission;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LoyaltyCatalog {
    private final LoyaltyCatalogRepository repository;
    private final LoyaltyAccess access;
    private final LoyaltyCommands commands;

    public PagedResponse<Program> programs(Pageable page) {
        access.require(Permission.CATALOG);
        return PagedResponse.of(repository.programs(page));
    }

    public PagedResponse<Reward> rewards(Pageable page) {
        access.require(Permission.CATALOG);
        return PagedResponse.of(repository.rewards(page, null, null));
    }

    public Program getProgram(UUID id) {
        access.require(Permission.CATALOG);
        return repository.program(id, false).orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    public Reward getReward(UUID id) {
        access.require(Permission.CATALOG);
        return repository.reward(id, false).orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    public Program saveProgram(UUID id, ProgramInput input, String key) {
        var actor = access.require(Permission.CATALOG);
        boolean create = id == null;
        var normalized = new ProgramInput(input.name(), input.description(),
                input.startsAt().truncatedTo(ChronoUnit.MICROS), input.endsAt().truncatedTo(ChronoUnit.MICROS),
                new TreeSet<>(input.provinceCodes()), input.version());
        return commands.run(actor.id(), create ? "PROGRAM_CREATE" : "PROGRAM_UPDATE", key,
                List.of(create ? "" : id, normalized), Program.class, () -> {
                    var previous = create ? null : lockProgram(id);
                    if (!create) {
                        checkVersion(input.version(), previous.version());
                    }
                    if (!normalized.startsAt().isBefore(normalized.endsAt())) {
                        throw reject(ErrorCode.VALIDATION_ERROR, "Program end must be after program start");
                    }
                    UUID target = create ? UUID.randomUUID() : id;
                    repository.saveProgram(target, normalized, create);
                    var current = repository.program(target, false).orElseThrow();
                    repository.audit(target, actor.id(), "PROGRAM_SAVE", commands.encode(previous), commands.encode(current));
                    return current;
                });
    }

    public Reward saveReward(UUID id, RewardInput input, String key) {
        var actor = access.require(Permission.CATALOG);
        boolean create = id == null;
        return commands.run(actor.id(), create ? "REWARD_CREATE" : "REWARD_UPDATE", key,
                List.of(create ? "" : id, input), Reward.class, () -> {
                    lockProgram(input.programId());
                    Reward previous = null;
                    if (!create) {
                        var existing = repository.reward(id, false).orElseThrow(() -> reject(ErrorCode.NOT_FOUND));
                        if (!existing.programId().equals(input.programId())) {
                            throw reject(ErrorCode.VALIDATION_ERROR, "A reward cannot move to a different program");
                        }
                        previous = lockReward(id);
                        checkVersion(input.version(), previous.version());
                    }
                    UUID target = create ? UUID.randomUUID() : id;
                    repository.saveReward(target, input, create);
                    var current = repository.reward(target, false).orElseThrow();
                    repository.audit(target, actor.id(), "REWARD_SAVE", commands.encode(previous), commands.encode(current));
                    return current;
                });
    }

    public Program publishProgram(UUID id, Publication input, String key) {
        var actor = access.require(Permission.PUBLISH);
        return commands.run(actor.id(), "PROGRAM_PUBLISH", key, List.of(id, input), Program.class, () -> {
            var previous = lockProgram(id);
            checkVersion(input.version(), previous.version());
            repository.publish(id, false, input.published());
            var current = repository.program(id, false).orElseThrow();
            repository.audit(id, actor.id(), "PROGRAM_PUBLICATION", commands.encode(previous), commands.encode(current));
            return current;
        });
    }

    public Reward publishReward(UUID id, Publication input, String key) {
        var actor = access.require(Permission.PUBLISH);
        return commands.run(actor.id(), "REWARD_PUBLISH", key, List.of(id, input), Reward.class, () -> {
            var previous = lockRewardAndProgram(id);
            checkVersion(input.version(), previous.version());
            repository.publish(id, true, input.published());
            var current = repository.reward(id, false).orElseThrow();
            repository.audit(id, actor.id(), "REWARD_PUBLICATION", commands.encode(previous), commands.encode(current));
            return current;
        });
    }

    Reward lockRewardAndProgram(UUID id) {
        var existing = repository.reward(id, false).orElseThrow(() -> reject(ErrorCode.NOT_FOUND));
        lockProgram(existing.programId());
        return lockReward(id);
    }

    private Program lockProgram(UUID id) {
        return repository.program(id, true).orElseThrow(() -> reject(ErrorCode.NOT_FOUND));
    }

    private Reward lockReward(UUID id) {
        return repository.reward(id, true).orElseThrow(() -> reject(ErrorCode.NOT_FOUND));
    }

    static void checkVersion(Long expected, long actual) {
        if (!Objects.equals(expected, actual)) {
            throw reject(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }
}
