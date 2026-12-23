package com.NTOUMarketplace.backend.moderation;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("member_trading_status")
public record TradingStatus(@Id long id, String status, int warningCount, Instant suspendedAt,
        Long suspendedBy, String sourceReportId, String reason, Instant updatedAt, long version) {
    public boolean suspended() { return "SUSPENDED".equals(status); }

    public static TradingStatus active(long id) {
        return new TradingStatus(id, "ACTIVE", 0, null, null, null, null, null, 0);
    }

    public TradingStatus change(String action, long admin, String report, String why, Instant now) {
        return switch (action) {
            case "WARN" -> new TradingStatus(id, status, warningCount + 1, suspendedAt,
                    suspendedBy, sourceReportId, reason, now, version + 1);
            case "SUSPEND" -> {
                if (suspended()) throw new IllegalStateException("會員已停權");
                yield new TradingStatus(id, "SUSPENDED", warningCount, now, admin, report, why, now, version + 1);
            }
            case "RESTORE" -> {
                if (!suspended()) throw new IllegalStateException("會員未停權");
                yield new TradingStatus(id, "ACTIVE", warningCount, null, null, null, null, now, version + 1);
            }
            default -> throw new IllegalArgumentException(action);
        };
    }
}
