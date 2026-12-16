package com.NTOUMarketplace.backend.review;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

public interface ReviewRepository extends MongoRepository<Review, String> {
    List<Review> findByAuthorOrderByCreatedAtDesc(Long author);
    List<Review> findByRecipientOrderByCreatedAtDesc(Long recipient);

    @Query(value = "{'entries.productId': ?0}", sort = "{'createdAt': -1}")
    List<Review> forProduct(String productId);
}
