package com.blueai.studio.service;

import com.blueai.studio.repository.BotSessionRepository;
import com.blueai.studio.repository.BotTurnRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

/**
 * Removes expired public-widget sessions and their idempotency records in
 * bounded batches using short transactions so cleanup never locks large tables.
 *
 * <p>Turns must be deleted before their parent session to satisfy the FK.</p>
 */
@Service
public class WidgetSessionCleanupService {

    static final int BATCH_SIZE = 1000;
    static final int MAX_BATCHES_PER_RUN = 20;

    private final BotSessionRepository sessionRepository;
    private final BotTurnRepository turnRepository;
    private final TransactionTemplate writeTransactionTemplate;

    public WidgetSessionCleanupService(
            BotSessionRepository sessionRepository,
            BotTurnRepository turnRepository
    ) {
        this(sessionRepository, turnRepository, null);
    }

    @Autowired
    public WidgetSessionCleanupService(
            BotSessionRepository sessionRepository,
            BotTurnRepository turnRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.sessionRepository = sessionRepository;
        this.turnRepository = turnRepository;
        this.writeTransactionTemplate = transactionManager == null
                ? null
                : new TransactionTemplate(transactionManager);
    }

    @Scheduled(
            fixedDelayString = "${app.widget.cleanup-interval:15m}",
            initialDelayString = "${app.widget.cleanup-interval:15m}"
    )
    public void deleteExpiredSessions() {
        Instant cutoff = Instant.now();
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            int deleted = inWriteTransaction(() -> {
                List<String> expiredIds = sessionRepository.findExpiredIdsBefore(
                        cutoff, PageRequest.of(0, BATCH_SIZE));
                if (expiredIds.isEmpty()) {
                    return 0;
                }
                turnRepository.deleteBySessionIdIn(expiredIds);
                return sessionRepository.deleteByIdIn(expiredIds);
            });
            if (deleted < BATCH_SIZE) {
                break;
            }
        }
    }

    private <T> T inWriteTransaction(Supplier<T> action) {
        return writeTransactionTemplate == null
                ? action.get()
                : writeTransactionTemplate.execute(status -> action.get());
    }
}
