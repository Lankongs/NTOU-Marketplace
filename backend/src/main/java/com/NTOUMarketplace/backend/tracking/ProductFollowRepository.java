package com.NTOUMarketplace.backend.tracking;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface ProductFollowRepository extends MongoRepository<ProductFollow, String> {
}
