package com.NTOUMarketplace.backend.moderation;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("disciplinary_actions")
public record DisciplinaryAction(@Id String id, long memberId, String reportId, String actionType,
        long adminId, String reason, String previousStatus, String newStatus, Instant createdAt) {}
