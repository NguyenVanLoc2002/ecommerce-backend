package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import static com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyCommands.reject;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.address.service.AddressService;
import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyRedemptionRepository;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyRedemptionRepository.Row;
import com.locnguyen.ecommerce.domains.customer.loyalty.service.LoyaltyAccess.Permission;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.customer.repository.MembershipLedgerRepository;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger;
import com.locnguyen.ecommerce.domains.customer.service.MembershipLedger.Document;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LoyaltyRedemptions {
    private final LoyaltyAccess access;
    private final LoyaltyCommands commands;
    private final LoyaltyCatalog catalog;
    private final LoyaltyCatalogRepository rewards;
    private final LoyaltyRedemptionRepository redemptions;
    private final CustomerRepository customers;
    private final MembershipLedgerRepository accounts;
    private final MembershipLedger ledger;
    private final AddressService addresses;

    public Catalog catalog(UUID programId, Pageable page) {
        Customer customer = currentCustomer(access.require(Permission.CUSTOMER).id());
        return new Catalog(customer.getLoyaltyPoints(), customer.getMembershipRecoveryPoints(),
                PagedResponse.of(rewards.rewards(page, programId, now())));
    }

    public Redemption create(CreateRedemption request, String key) {
        UUID actor = access.require(Permission.CUSTOMER).id();
        return commands.run(actor, "REDEEM", key, request, Redemption.class, () -> {
            Customer customer = currentCustomer(actor);
            lock(customer);
            var reward = catalog.lockRewardAndProgram(request.rewardId());
            Instant instant = now();
            if (!reward.published() || !reward.program().activeAt(instant)) {
                throw reject(ErrorCode.LOYALTY_INACTIVE);
            }
            if (request.rewardVersion() > reward.version()
                    || request.rewardVersion() < rewards.configurationVersion(reward.id())) {
                throw reject(ErrorCode.CONCURRENT_MODIFICATION);
            }
            var shipping = addresses.findShippingAddress(customer.getId(), request.addressId())
                    .orElseThrow(() -> reject(ErrorCode.ADDRESS_NOT_FOUND));
            if (shipping.getProvinceCode() == null || shipping.getWardCode() == null
                    || !reward.program().provinceCodes().contains(shipping.getProvinceCode())) {
                throw reject(ErrorCode.LOYALTY_OUTSIDE_PILOT);
            }
            if (reward.availableStock() == 0) {
                throw reject(ErrorCode.LOYALTY_STOCK_EXHAUSTED);
            }
            if (redemptions.quotaUsed(customer.getId(), reward) >= reward.customerLimit()) {
                throw reject(ErrorCode.LOYALTY_LIMIT_REACHED);
            }
            if (customer.getMembershipRecoveryPoints() != 0) {
                throw reject(ErrorCode.LOYALTY_RECOVERY_PENDING);
            }
            long before = customer.getLoyaltyPoints();
            if (before < reward.points()) {
                throw reject(ErrorCode.LOYALTY_INSUFFICIENT_POINTS);
            }

            UUID id = UUID.randomUUID();
            var delivery = new Delivery(shipping.getReceiverName(), shipping.getPhoneNumber(), shipping.getFullAddress(),
                    shipping.getProvinceCode(), shipping.getWardCode());
            redemptions.create(id, customer.getId(), reward, instant, LoyaltyTime.target(instant),
                    commands.encode(delivery));
            rewards.moveStock(reward.id(), -1);
            long after = ledger.debitRedemption(customer, id, policyVersion(reward.program().version()), reward.points(),
                    new Document(actor, "ACCEPTED", id.toString(), "Loyalty redemption accepted"));
            redemptions.appendEvent(id, new AuditEvent("ACCEPTED", actor, null, id.toString(), instant, before, after));
            return view(read(id), after, true, false, instant);
        });
    }

    public PagedResponse<Redemption> listMine(Pageable page) {
        UUID customer = currentCustomer(access.require(Permission.CUSTOMER).id()).getId();
        return list(customer, null, null, page);
    }

    public PagedResponse<Redemption> listAdmin(UUID customer, Status status, Boolean review, Pageable page) {
        access.require(Permission.READ);
        return list(customer, status, review, page);
    }

    public Redemption getMine(UUID id) {
        Row row = owned(id, access.require(Permission.CUSTOMER).id());
        return view(row, row.availablePoints(), true, false, now());
    }

    public Redemption getAdmin(UUID id) {
        access.require(Permission.READ);
        Row row = read(id);
        return view(row, row.availablePoints(), true, true, now());
    }

    public Redemption cancel(UUID id, Cancel input, String key) {
        UUID actor = access.require(Permission.CUSTOMER).id();
        var owned = owned(id, actor);
        return commands.run(actor, "CUSTOMER_CANCEL", key, List.of(id, input), Redemption.class,
                () -> mutate(owned, actor, "CANCEL", input.reason(), null, null, false, false));
    }

    public Redemption claim(UUID id, Claim input, String key) {
        UUID actor = access.require(Permission.CUSTOMER).id();
        var owned = owned(id, actor);
        return commands.run(actor, "CUSTOMER_CLAIM", key, List.of(id, input), Redemption.class,
                () -> mutate(owned, actor, "CLAIM_" + input.claimType().name(), input.reason(), input.documentRef(),
                        null, false, false));
    }

    public Redemption act(UUID id, Action input, String key) {
        var permission = switch (input.action()) {
            case BEGIN_HANDOVER, FULFILL, FULFILL_REPLACEMENT, CONFIRM_RESTOCK -> Permission.HANDOVER;
            case CANCEL -> Permission.CANCEL;
            case SHOP_UNABLE, REFUND, REPLACE, REJECT_CLAIM, REPLACEMENT_UNABLE -> Permission.RESOLVE;
            case EXCEPTIONAL_REFUND -> Permission.APPROVE;
        };
        UUID actor = access.require(permission).id();
        var redemption = read(id);
        return commands.run(actor, "ADMIN_" + input.action().name(), key, List.of(id, input), Redemption.class,
                () -> mutate(redemption, actor, input.action().name(), input.reason(), input.documentRef(),
                        input.receivedAt(), input.restockConfirmed(), true));
    }

    private Redemption mutate(Row reference, UUID actor, String action, String reason, String evidence,
            Instant receivedAt, boolean restock, boolean admin) {
        var customer = customers.findByIdAndDeletedFalse(reference.customerId())
                .orElseThrow(() -> reject(ErrorCode.CUSTOMER_NOT_FOUND));
        lock(customer);
        var row = redemptions.find(reference.id(), true).orElseThrow(() -> reject(ErrorCode.NOT_FOUND));
        Instant instant = now();
        Status next = transition(row, action, receivedAt, instant);
        boolean confirmRestock = action.equals("CONFIRM_RESTOCK");
        boolean reversing = !confirmRestock && (next == Status.CANCELLED || next == Status.REFUNDED);
        boolean replacing = next == Status.REPLACEMENT_PENDING;
        if (restock && !reversing && !replacing && !confirmRestock) {
            throw reject(ErrorCode.VALIDATION_ERROR, "Restock confirmation requires a refund, cancellation or replacement");
        }

        long movement = (restock || confirmRestock ? 1 : 0) - (replacing ? 1 : 0);
        if (movement != 0 || replacing) {
            Reward reward = catalog.lockRewardAndProgram(row.rewardId());
            if (movement < 0 && reward.availableStock() == 0) {
                throw reject(ErrorCode.LOYALTY_STOCK_EXHAUSTED);
            }
            if (movement > 0 && reward.availableStock() == Long.MAX_VALUE) {
                throw reject(ErrorCode.VALIDATION_ERROR, "Gift stock is out of range");
            }
        }

        long before = customer.getLoyaltyPoints();
        long after = before;
        String document = evidence != null ? evidence : row.id().toString();
        if (reversing) {
            after = ledger.reverseRedemption(customer, row.id(), policyVersion(row.programVersion()),
                    new Document(actor, action, document, reason));
        }
        if (movement != 0) {
            rewards.moveStock(row.rewardId(), movement);
        }
        Instant receipt = receivedAt == null ? row.receivedAt() : receivedAt.truncatedTo(ChronoUnit.MICROS);
        redemptions.setStatus(row.id(), next, receipt, reversing && !restock);
        redemptions.appendEvent(row.id(), new AuditEvent(action, actor, reason, document, instant, before, after));
        return view(read(row.id()), after, true, admin, instant);
    }

    private static Status transition(Row row, String action, Instant receivedAt, Instant instant) {
        boolean handover = action.equals("FULFILL") || action.equals("FULFILL_REPLACEMENT");
        if (handover) {
            if (receivedAt == null || receivedAt.isBefore(row.acceptedAt()) || receivedAt.isAfter(instant)
                    || (row.receivedAt() != null && receivedAt.isBefore(row.receivedAt()))) {
                throw reject(ErrorCode.VALIDATION_ERROR, "Provide a verified receipt time");
            }
        } else if (receivedAt != null) {
            throw reject(ErrorCode.VALIDATION_ERROR, "Receipt time is valid only for handover");
        }
        if (action.startsWith("CLAIM_")) {
            requireState(row, Status.FULFILLED);
            if (instant.isAfter(LoyaltyTime.claimDeadline(row.receivedAt()))) {
                throw reject(ErrorCode.LOYALTY_CLAIM_WINDOW_EXPIRED);
            }
            return Status.CLAIM_REQUESTED;
        }

        return switch (action) {
            case "BEGIN_HANDOVER" -> from(row, Status.HANDOVER_PENDING, Status.ACCEPTED);
            case "FULFILL" -> from(row, Status.FULFILLED, Status.ACCEPTED, Status.HANDOVER_PENDING);
            case "CANCEL" -> from(row, Status.CANCELLED, Status.ACCEPTED);
            case "SHOP_UNABLE" -> from(row, Status.CANCELLED, Status.ACCEPTED, Status.HANDOVER_PENDING);
            case "REFUND" -> from(row, Status.REFUNDED, Status.CLAIM_REQUESTED);
            case "EXCEPTIONAL_REFUND" -> from(row, Status.REFUNDED, Status.FULFILLED, Status.CLAIM_REQUESTED);
            case "REPLACE" -> from(row, Status.REPLACEMENT_PENDING, Status.CLAIM_REQUESTED);
            case "FULFILL_REPLACEMENT" -> from(row, Status.FULFILLED, Status.REPLACEMENT_PENDING);
            case "REJECT_CLAIM" -> from(row, Status.FULFILLED, Status.CLAIM_REQUESTED);
            case "REPLACEMENT_UNABLE" -> from(row, Status.REFUNDED, Status.REPLACEMENT_PENDING);
            case "CONFIRM_RESTOCK" -> {
                requireState(row, Status.CANCELLED, Status.REFUNDED);
                if (!row.restockPending()) {
                    throw reject(ErrorCode.LOYALTY_INVALID_TRANSITION);
                }
                yield row.status();
            }
            default -> throw new IllegalStateException("Unknown Loyalty action");
        };
    }

    private PagedResponse<Redemption> list(UUID customer, Status status, Boolean review, Pageable page) {
        Instant instant = now();
        return PagedResponse.of(redemptions.page(customer, status, review, instant.minus(LoyaltyTime.REVIEW_DELAY), page))
                .map(row -> view(row, row.availablePoints(), false, false, instant));
    }

    private Redemption view(Row row, long available, boolean detail, boolean admin, Instant instant) {
        boolean review = switch (row.status()) {
            case ACCEPTED, HANDOVER_PENDING, CLAIM_REQUESTED, REPLACEMENT_PENDING ->
                !instant.isBefore(row.acceptedAt().plus(LoyaltyTime.REVIEW_DELAY));
            default -> false;
        };
        List<AuditEvent> events = detail ? redemptions.events(row.id()) : List.of();
        if (!admin) {
            events = events.stream().map(event -> new AuditEvent(event.action(), null, null, null,
                    event.occurredAt(), event.availableBefore(), event.availableAfter())).toList();
        }
        return new Redemption(row.id(), row.customerId(), row.rewardId(), row.programId(), row.rewardName(),
                row.rewardVersion(), row.points(), available, row.status(), row.acceptedAt(), row.targetAt(),
                row.receivedAt(), review, events, admin ? commands.decode(row.deliveryJson(), Delivery.class) : null,
                admin ? row.restockPending() : null);
    }

    private Row owned(UUID id, UUID actor) {
        var customer = currentCustomer(actor);
        var row = read(id);
        if (!Objects.equals(row.customerId(), customer.getId())) {
            throw new AppException(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private Row read(UUID id) {
        return redemptions.find(id, false).orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }

    private Customer currentCustomer(UUID actor) {
        return customers.findByUserIdAndDeletedFalse(actor)
                .orElseThrow(() -> new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
    }

    private void lock(Customer customer) {
        accounts.lock(customer);
        if (customer.isDeleted()) {
            throw reject(ErrorCode.CUSTOMER_NOT_FOUND);
        }
    }

    private static Status from(Row row, Status next, Status... previous) {
        requireState(row, previous);
        return next;
    }

    private static void requireState(Row row, Status... expected) {
        if (!List.of(expected).contains(row.status())) {
            throw reject(ErrorCode.LOYALTY_INVALID_TRANSITION);
        }
    }

    private static String policyVersion(long programVersion) {
        return "redemption-v1:" + programVersion;
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
