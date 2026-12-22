
package com.NTOUMarketplace.backend.order;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.NTOUMarketplace.backend.product.DirectProductStreamService;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductCatalogStreamService;
import com.NTOUMarketplace.backend.cart.CartOrderSyncService;
import com.NTOUMarketplace.backend.auth.MemberRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationEventPublisherAware;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderCreationService implements ApplicationEventPublisherAware {

    private static final Logger log = LoggerFactory.getLogger(OrderCreationService.class);

    private final OrderCheckoutPreparationService preparationService;
    private final OrderInventoryService inventoryService;
    private final OrderRepository orderRepository;
    private final MemberRepository memberRepository;
    private final OrderSubmissionService submissionService;
    private final OrderSubmissionRepository submissionRepository;
    private final CartOrderSyncService cartOrderSyncService;
    private final DirectProductStreamService directProductStreamService;
    private final ProductCatalogStreamService productCatalogStreamService;

    private ApplicationEventPublisher events;

    // 新增：訂單通知待處理紀錄的 Repository
    private final OrderNotificationOutboxRepository outboxRepository;

    public OrderCreationService(
            OrderCheckoutPreparationService preparationService,
            OrderInventoryService inventoryService,
            OrderRepository orderRepository,
            MemberRepository memberRepository,
            OrderSubmissionService submissionService,
            OrderSubmissionRepository submissionRepository,
            OrderNotificationOutboxRepository outboxRepository,
            CartOrderSyncService cartOrderSyncService) {
        this(
                preparationService,
                inventoryService,
                orderRepository,
                memberRepository,
                submissionService,
                submissionRepository,
                outboxRepository,
                cartOrderSyncService,
                null,
                null
        );
    }

    public OrderCreationService(
            OrderCheckoutPreparationService preparationService,
            OrderInventoryService inventoryService,
            OrderRepository orderRepository,
            MemberRepository memberRepository,
            OrderSubmissionService submissionService,
            OrderSubmissionRepository submissionRepository,
            OrderNotificationOutboxRepository outboxRepository,
            CartOrderSyncService cartOrderSyncService,
            DirectProductStreamService directProductStreamService) {
        this(
                preparationService,
                inventoryService,
                orderRepository,
                memberRepository,
                submissionService,
                submissionRepository,
                outboxRepository,
                cartOrderSyncService,
                directProductStreamService,
                null
        );
    }

    // Spring Boot 自動提供下單流程需要的元件
    @Autowired
    public OrderCreationService(
            OrderCheckoutPreparationService preparationService,
            OrderInventoryService inventoryService,
            OrderRepository orderRepository,
            MemberRepository memberRepository,
            OrderSubmissionService submissionService,
            OrderSubmissionRepository submissionRepository,
            OrderNotificationOutboxRepository outboxRepository,
            CartOrderSyncService cartOrderSyncService,
            DirectProductStreamService directProductStreamService,
            ProductCatalogStreamService productCatalogStreamService) {

        this.preparationService = preparationService;
        this.inventoryService = inventoryService;
        this.orderRepository = orderRepository;
        this.memberRepository = memberRepository;
        this.submissionService = submissionService;
        this.submissionRepository = submissionRepository;
        this.outboxRepository = outboxRepository;
        this.cartOrderSyncService = cartOrderSyncService;
        this.directProductStreamService = directProductStreamService;
        this.productCatalogStreamService = productCatalogStreamService;
    }

    @Override
    public void setApplicationEventPublisher(ApplicationEventPublisher events) {
        this.events = events;
    }

    public void cancelDeniedAttempt(Long buyerId, String requestKey) {
        submissionService.cancelSubmission(buyerId, requestKey);
    }

    // 此方法必須由 Controller 在 createOrders 的 Transaction 開始之前呼叫。
    // 斷網時 GET 可以查到 pending，不再依賴 Transaction 提交才看得到 UUID。
    public void registerCheckoutAttempt(Long buyerId, String requestKey) {
        submissionService.register(buyerId, requestKey);
    }

    // 正式建立訂單
    // 將已登記 pending 的提交紀錄鎖定，並與庫存、訂單、通知事件一併提交。
    @Transactional(transactionManager = "mongoTransactionManager")
    public List<Order> createOrders(
            CreateOrderRequest request,
            Long buyerId,
            String buyerName,
            String requestKey) {

        CheckoutAccess.check(memberRepository, request, buyerId, buyerId, true);
        // 第一步：建立防止重複提交的紀錄
        OrderSubmission submission =
                submissionService.reserve(buyerId, requestKey);

        // 第二步：驗證商品、收件資料、運費和金額
        List<OrderCheckoutPreparationService.PreparedOrder> preparedOrders =
                preparationService.prepare(request, buyerId);

        if (preparedOrders.isEmpty()
                || preparedOrders.size() != request.groups().size()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單資料不正確");
        }

        // 建立訂單前，確認價格與買家同意的內容一致
        validateConfirmedPrices(request, preparedOrders);
        preparedOrders.stream().map(OrderCheckoutPreparationService.PreparedOrder::sellerId)
                .distinct().sorted().forEach(sellerId ->
                        CheckoutAccess.check(memberRepository, request, buyerId, sellerId, true));
        List<Order> createdOrders = new ArrayList<>();
        List<String> createdOrderIds = new ArrayList<>();
        Map<String, Product> updatedProductsById = new LinkedHashMap<>();

        // 第三步：依照每位賣家建立一張訂單
        for (int i = 0; i < preparedOrders.size(); i++) {

            OrderCheckoutPreparationService.PreparedOrder prepared =
                    preparedOrders.get(i);

            CreateOrderRequest.Group group =
                    request.groups().get(i);

            List<OrderItem> orderItems = new ArrayList<>();

            // 第四步：扣除這張訂單內各項商品的庫存
            for (OrderCheckoutPreparationService.PreparedItem item
                    : prepared.items()) {

                Product updatedProduct = item.auction()
                        ? inventoryService.claimAuction(item.productId(),buyerId,item.unitPrice())
                        : inventoryService.decreaseStock(
                        item.productId(),
                        item.quantity()
                );

                // 再次確認商品資訊沒有發生不允許的變化（剛買完最後一件時允許已轉為 sold 且庫存為 0）
                if (updatedProduct == null
                        || !Objects.equals(
                                updatedProduct.getSellerId(),
                                prepared.sellerId())
                        || !Objects.equals(
                                updatedProduct.getName(),
                                item.name())
                        || !Objects.equals(
                                item.auction() ? updatedProduct.getCurrentPrice() : updatedProduct.getPrice(),
                                item.unitPrice())
                        || (!item.auction() && (!"direct".equals(updatedProduct.getType())
                        || !(
                                "selling".equals(updatedProduct.getStatus())
                                || ("sold".equals(updatedProduct.getStatus())
                                        && updatedProduct.getQuantity() != null
                                        && updatedProduct.getQuantity() == 0)
                        )))
                        || !OrderShippingMethods.supports(
                                updatedProduct.getShipping(),
                                prepared.shippingCode())) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品資料已變更，請重新結帳");
                }

                if (updatedProduct.getId() != null) {
                    updatedProductsById.put(updatedProduct.getId(), updatedProduct);
                }

                // 使用後端商品資料建立訂單商品快照
                OrderItem orderItem = new OrderItem(
                        item.productId(),
                        null,
                        updatedProduct.getName(),
                        updatedProduct.getImage(),
                        item.unitPrice(),
                        item.quantity()
                );

                if (item.auction()) orderItem.markAuction();
                orderItems.add(orderItem);
            }

            
            // 第五步：取得賣家名稱並建立訂單物件
            String sellerName = memberRepository
                    .findById(prepared.sellerId())
                    .map(MemberRepository.Member::displayName)
                    .filter(name -> !name.isBlank())
                    .orElse("賣家 #" + prepared.sellerId());

            Order order = Order.createProcessing(
                    buyerId,
                    prepared.sellerId(),
                    buyerName,
                    sellerName,
                    orderItems,
                    prepared.shippingCode(),
                    group.shippingInfo(),
                    prepared.shippingFee(),
                    prepared.subtotal(),
                    prepared.totalAmount()
            );


            // 標記交易內已扣除庫存
            order.markInventoryAdjusted();

            // 第六步：將訂單寫入 MongoDB
            Order savedOrder = orderRepository.save(order);

            if (savedOrder == null
                    || savedOrder.getId() == null
                    || savedOrder.getId().isBlank()) {

                throw new IllegalStateException(
                        "訂單儲存失敗，未取得訂單 ID");
            }

            for (OrderItem oi : orderItems) {
                if (oi.isAuction()) inventoryService.markAwardOrdered(oi.getProductId(), buyerId, savedOrder.getId());
            }

            createdOrders.add(savedOrder);
            createdOrderIds.add(savedOrder.getId());

            // 第七步：建立一筆對應賣家的待通知事件
            // 每張訂單只建立一筆事件
            if (orderItems.isEmpty()) {
                throw new IllegalStateException(
                        "訂單沒有商品，無法建立通知事件");
            }

            // 先以第一件商品作為通知顯示的代表商品
            OrderItem firstItem = orderItems.get(0);

            OrderNotificationOutbox event =
                    OrderNotificationOutbox.create(
                            savedOrder.getId(),
                            prepared.sellerId(),
                            firstItem.getProductId(),
                            firstItem.getName()
                    );

            event.describeItems(orderItems);

            // 使用 insert，避免覆蓋已有的通知事件
            // 這裡只儲存待通知紀錄，不會立即通知賣家
            OrderNotificationOutbox savedEvent =
                    outboxRepository.insert(event);

            if (savedEvent == null
                    || !Objects.equals(
                            savedEvent.getId(),
                            savedOrder.getId())) {

                throw new IllegalStateException(
                        "訂單通知事件儲存失敗");
            }
        }

        // ========================================
        // 訂單建立後，同步扣除 MongoDB 購物車
        // ========================================
        if (!preparedOrders.get(0).items().get(0).auction()) cartOrderSyncService.deductPurchasedItems(
                buyerId,
                createdOrders
        );

        // 第八步：更新提交紀錄，保存全部訂單 ID
        submission.markCompleted(createdOrderIds);

        OrderSubmission savedSubmission =
                submissionRepository.save(submission);

        if (savedSubmission == null
                || !"completed".equals(savedSubmission.getStatus())) {

            throw new IllegalStateException(
                    "結帳提交紀錄更新失敗");
        }

        if (events != null && TransactionSynchronizationManager.isSynchronizationActive()) {
            var dispatch = new OrderNotificationFastDispatcher.OrdersCommitted(
                    List.copyOf(createdOrderIds));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        events.publishEvent(dispatch);
                    } catch (RuntimeException ex) {
                        log.warn("訂單已成立，即時派送交由通知排程處理", ex);
                    }
                }
            });
        }

        // 交易提交後推播直購商品最新庫存（避免交易回滾時誤推播）
        scheduleStockBroadcastAfterCommit(List.copyOf(updatedProductsById.values()));

        return List.copyOf(createdOrders);
    }

    // ========================================
    // 驗證買家最後確認的商品價格與運費
    // ========================================
    private void validateConfirmedPrices(
            CreateOrderRequest request,
            List<OrderCheckoutPreparationService.PreparedOrder> preparedOrders) {

        if (request == null
                || request.groups() == null
                || request.groups().size() != preparedOrders.size()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "訂單資料不正確"
            );
        }

        // 逐一檢查每個賣家的訂單群組
        for (int i = 0; i < preparedOrders.size(); i++) {

            CreateOrderRequest.Group group =
                    request.groups().get(i);

            OrderCheckoutPreparationService.PreparedOrder prepared =
                    preparedOrders.get(i);

            if (group == null
                    || group.items() == null
                    || group.items().size() != prepared.items().size()) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "訂單商品資料不正確"
                );
            }

            // 檢查確認運費是否存在
            if (group.confirmedShippingFee() == null
                    || group.confirmedShippingFee() < 0) {

                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "缺少買家確認的運費"
                );
            }

            // 比較最新運費
            if (group.confirmedShippingFee().intValue()
                    != prepared.shippingFee()) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "運費已變動，請重新確認結帳金額"
                );
            }

            // 逐一比對商品價格
            for (int j = 0; j < prepared.items().size(); j++) {

                CreateOrderRequest.Item item =
                        group.items().get(j);

                OrderCheckoutPreparationService.PreparedItem preparedItem =
                        prepared.items().get(j);

                if (item == null
                        || item.confirmedUnitPrice() == null
                        || item.confirmedUnitPrice() < 0) {

                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "缺少買家確認的商品價格"
                    );
                }

                // 確認商品 ID 與數量仍對應同一筆商品
                if (!Objects.equals(
                            item.productId(),
                            preparedItem.productId())
                        || !Objects.equals(
                            item.quantity(),
                            preparedItem.quantity())) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品資料已變更，請重新結帳"
                    );
                }

                // 比較買家確認的價格與後端最新價格
                if (item.confirmedUnitPrice().intValue()
                        != preparedItem.unitPrice()) {

                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "商品價格已變動，請重新確認結帳金額"
                    );
                }
            }
        }
    }

    private void scheduleStockBroadcastAfterCommit(List<Product> products) {
        if ((directProductStreamService == null && productCatalogStreamService == null) || products.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broadcastStockUpdatesSafely(products);
                }
            });
            return;
        }
        broadcastStockUpdatesSafely(products);
    }

    private void broadcastStockUpdatesSafely(List<Product> products) {
        for (Product product : products) {
            if (directProductStreamService != null) {
                try {
                    directProductStreamService.broadcastStockUpdate(product);
                } catch (RuntimeException ex) {
                    log.warn("結帳成功但推播直購商品庫存失敗: productId={}", product.getId(), ex);
                }
            }
            if (productCatalogStreamService != null) {
                try {
                    productCatalogStreamService.broadcastUpsert(product);
                } catch (RuntimeException ex) {
                    log.warn("結帳成功但推播公開列表庫存更新失敗: productId={}", product.getId(), ex);
                }
            }
        }
    }
}
