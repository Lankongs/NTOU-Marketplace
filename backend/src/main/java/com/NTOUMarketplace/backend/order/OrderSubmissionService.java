
package com.NTOUMarketplace.backend.order;

import java.util.UUID;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.data.domain.Sort;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderSubmissionService {

    private final OrderSubmissionRepository repository;
    private final MongoOperations mongoOperations;

    // 逾時並非直接判定失敗；僅嘗試以同一筆 UUID 紀錄的條件式寫入註銷。
    // 正式啟用前須驗證 MongoDB transaction 與取消同時執行的競態。
    @Value("${checkout.abandonment.enabled:false}")
    private boolean automaticAbandonmentEnabled;

    @Value("${checkout.abandonment.timeout-seconds:60}")
    private long abandonmentTimeoutSeconds;

    // 正式環境使用同一個 MongoOperations 參與下單 Transaction 的寫入鎖。
    @Autowired
    public OrderSubmissionService(
            OrderSubmissionRepository repository,
            MongoOperations mongoOperations) {
        this.repository = repository;
        this.mongoOperations = mongoOperations;
    }

    // 保留既有 Mockito/舊整合測試的建構方式。
    public OrderSubmissionService(OrderSubmissionRepository repository) {
        this.repository = repository;
        this.mongoOperations = null;
    }

    // 在「建立訂單的 Transaction 之外」呼叫，讓 GET 立即看得見 pending。
    // 已存在的 UUID 絕不能重新登記或覆蓋，包括 cancelled。
    public OrderSubmission register(Long buyerId, String requestKey) {
        validateBuyer(buyerId);
        validateRequestKey(requestKey);
        try {
            return repository.insert(OrderSubmission.createPending(buyerId, requestKey));
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "本次結帳已登記，請先查詢原結帳結果");
        }
    }

    private void validateBuyer(Long buyerId) {
        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "請先登入");
        }
    }

    // 操作同一筆紀錄的原子轉換。Transaction 內外競爭同一文件，
    // 不能用先 findById 再 save 的讀後寫方式模擬 CAS。
    private OrderSubmission transition(
            String id, String from, String to) {
        Query query = new Query(Criteria.where("_id").is(id)
                .and("status").is(from));
        Update update = new Update().set("status", to);
        return mongoOperations.findAndModify(
                query, update,
                FindAndModifyOptions.options().returnNew(true),
                OrderSubmission.class);
    }

    // 後端排程，不依賴使用者保持瀏覽器開啟。
    // 只挑選已逾時的 pending，每次最多處理 100 筆，避免大批量長時間佔用。
    // 真正處理中且正在寫入 UUID 文件的交易，會與這個條件式寫入衝突。
    @Scheduled(fixedDelayString = "${checkout.abandonment.scan-delay-ms:15000}")
    public void cancelExpiredPendingSubmissions() {
        if (!automaticAbandonmentEnabled || mongoOperations == null) return;
        Instant cutoff = Instant.now().minusSeconds(Math.max(60L, abandonmentTimeoutSeconds));
        Query query = new Query(Criteria.where("status").is("pending")
                .and("createdAt").lte(cutoff))
                .with(Sort.by(Sort.Direction.ASC, "createdAt"))
                .limit(100);
        List<OrderSubmission> expired = mongoOperations.find(query, OrderSubmission.class);
        for (OrderSubmission submission : expired) {
            try {
                transition(submission.getId(), "pending", "cancelled");
            } catch (DataAccessException ex) {
                // 可能仍在提交；不宣稱註銷成功，下次排程再確認。
                // 實際成功與否應以資料庫的最新狀態為準。
            }
        }
    }

    // 驗證前端傳來的 requestKey 是否為標準 UUID
    public void validateRequestKey(String requestKey) {

        if (requestKey == null || requestKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "缺少結帳請求識別碼");
        }

        try {
            UUID uuid = UUID.fromString(requestKey);

            // 要求完整且標準的 UUID 格式
            if (!uuid.toString().equals(requestKey)) {
                throw new IllegalArgumentException(
                        "UUID 格式不正確");
            }

        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "結帳請求識別碼格式不正確");
        }
    }

    // 建立訂單交易開始時，取得 UUID 對應文件的交易寫入鎖。
    // HTTP 正式流程先在交易外 register(pending)，此處將 pending -> processing。
    public OrderSubmission reserve(
            Long buyerId,
            String requestKey) {

        // 檢查買家身分
        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入");
        }

        // 檢查 requestKey
        validateRequestKey(requestKey);

        String id = buyerId + ":" + requestKey;
        if (mongoOperations != null) {
            // 交易的第一筆寫入鎖定 submission 文件。
            // 取消 API 也只能寫同一文件：最多一方能成功提交。
            OrderSubmission claimed = transition(id, "pending", "processing");
            if (claimed != null) {
                return claimed;
            }
            // 有任何已提交狀態時，必須拒絕重複下單。
            if (repository.existsById(id)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "這筆結帳已存在，請先查詢處理結果");
            }
        }

        // 相容舊整合測試直接呼叫 createOrders()，沒有事先 register。
        // 正式 HTTP 路徑會先 register，正常不會進入這個分支。
        OrderSubmission submission = OrderSubmission.create(buyerId, requestKey);
        try {
            return repository.insert(submission);

        } catch (DuplicateKeyException ex) {

            // 代表相同買家的相同請求已被提交
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "此筆結帳請求已經提交，請勿重複下單");
        }
    }


    // 根據買家 ID 與結帳 UUID 查詢提交紀錄
    // 僅供查詢，不會建立訂單或修改庫存
    public Optional<OrderSubmission> findByBuyerAndRequestKey(
            Long buyerId,
            String requestKey) {

        if (buyerId == null || buyerId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "請先登入"
            );
        }

        // 沿用原本 UUID 格式驗證
        validateRequestKey(requestKey);

        // 使用買家 ID + UUID 查詢，避免讀取別人的紀錄
        return repository
                .findById(buyerId + ":" + requestKey)
                .filter(submission ->
                        buyerId.equals(submission.getBuyerId())
                        && requestKey.equals(submission.getRequestKey())
                );
    }


    // 不會刪除 UUID；只允許 pending -> cancelled。
    // processing/completed 都不能宣稱取消成功。
    public OrderSubmission cancelSubmission(Long buyerId, String requestKey) {
        validateBuyer(buyerId);
        validateRequestKey(requestKey);
        String id = buyerId + ":" + requestKey;

        if (mongoOperations != null) {
            try {
                OrderSubmission cancelled = transition(id, "pending", "cancelled");
                if (cancelled != null) return cancelled;
            } catch (DataAccessException ex) {
                // 與尚未提交的交易競爭時可能發生寫入衝突。
                // 不准回傳成功讓前端清除 UUID。
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "結帳正在提交或狀態尚未確認，請重新查詢", ex);
            }
        }

        Optional<OrderSubmission> existing = repository.findById(id);
        if (existing.isPresent()) {
            OrderSubmission submission = existing.get();
            if (!buyerId.equals(submission.getBuyerId())
                    || !requestKey.equals(submission.getRequestKey())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "結帳紀錄與買家不符");
            }
            if ("cancelled".equals(submission.getStatus())) return submission;
            // 只有在測試使用純 Mockito Repository 時，才會遇到 pending
            // 但缺乏 MongoOperations；這種情況不能假裝取消成功。
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "結帳正在提交或已經成立，不能註銷");
        }

        // POST 甚至可能還沒到達 register()：先寫入永久墓碑。
        // 以唯一 _id 與晚到的 POST 爭用同一鍵。
        try {
            return repository.insert(OrderSubmission.createCancelled(buyerId, requestKey));
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "結帳狀態已變動，請重新查詢");
        }
    }
}
