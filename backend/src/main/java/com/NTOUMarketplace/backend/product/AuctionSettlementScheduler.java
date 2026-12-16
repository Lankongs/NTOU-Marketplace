package com.NTOUMarketplace.backend.product;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定期掃描已逾結標時間但尚未結算的競標商品，兜底完成狀態轉換與通知發送。
 */
@Component
@ConditionalOnProperty(
    name = "auction.settlement.enabled",
    havingValue = "true",
    matchIfMissing = true
)
public class AuctionSettlementScheduler {

    private static final Logger log = LoggerFactory.getLogger(AuctionSettlementScheduler.class);
    private final AuctionService auctionService;

    public AuctionSettlementScheduler(AuctionService auctionService) {
        this.auctionService = auctionService;
    }

    @Scheduled(
        fixedDelayString = "${auction.settlement.interval-ms:10000}",
        initialDelayString = "${auction.settlement.initial-delay-ms:10000}"
    )
    public void settleExpiredAuctions() {
        try {
            int settled = auctionService.settleExpiredAuctions();
            if (settled > 0) {
                log.info("定期排程已完成 {} 件到期競標商品結標", settled);
            }
        } catch (RuntimeException ex) {
            log.warn("定期結算到期競標商品時發生錯誤", ex);
        }
    }
}
