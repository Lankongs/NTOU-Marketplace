
package com.NTOUMarketplace.backend.order;

import org.springframework.data.mongodb.repository.MongoRepository;

// 負責讀取與儲存賣家的運費設定
public interface SellerShippingSettingsRepository
        extends MongoRepository<SellerShippingSettings, Long> {
}
