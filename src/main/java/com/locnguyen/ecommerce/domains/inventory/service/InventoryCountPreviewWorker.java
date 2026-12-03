package com.locnguyen.ecommerce.domains.inventory.service;

import com.locnguyen.ecommerce.domains.inventory.repository.InventoryCountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class InventoryCountPreviewWorker {

    private final InventoryCountRepository repository;
    private final InventoryCountService service;

    @Scheduled(fixedDelayString = "${app.inventory.count-preview-delay-ms:2000}")
    public void run() {
        for (var id : repository.findQueuedIds(10)) {
            try {
                service.processPreview(id);
            } catch (RuntimeException ex) {
                log.warn("Inventory count preview {} failed and remains queued", id, ex);
            }
        }
    }
}
