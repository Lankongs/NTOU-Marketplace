package com.NTOUMarketplace.backend.tracking;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ProductFollowRepository extends MongoRepository<ProductFollow, String> {
    List<ProductFollow> findByMemberIdOrderByCreatedAtDescIdDesc(long memberId);
}
