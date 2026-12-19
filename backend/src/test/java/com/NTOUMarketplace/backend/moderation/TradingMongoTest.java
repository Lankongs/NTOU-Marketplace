package com.NTOUMarketplace.backend.moderation;

import com.mongodb.client.*;
import com.NTOUMarketplace.backend.tracking.ProductFollow;
import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.cart.CartOrderSyncService;
import com.NTOUMarketplace.backend.notification.*;
import com.NTOUMarketplace.backend.order.*;
import com.NTOUMarketplace.backend.product.*;
import com.NTOUMarketplace.backend.report.*;
import java.time.Instant;
import java.util.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.*;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@EnabledIfEnvironmentVariable(named="NTOU_LOCAL_REPORT_TEST", matches="1")
class TradingMongoTest {
    private MongoClient client;
    private String database;
    private MongoTemplate db;
    private TransactionTemplate tx;
    private MongoTransactionManager manager;
    private ProductService products;
    private AuctionService auctions;
    private AwardCheckout awards;
    private OrderCreationService orders;
    private MemberRepository members;
    private final Map<String,String> meet = Map.of("meetingPlace","海大","meetingTime","2030-01-01T12:00");
    private final AwardCheckout.Request request = new AwardCheckout.Request("meet",meet,0,110);
    private final UsernamePasswordAuthenticationToken buyer = new UsernamePasswordAuthenticationToken("u2", null);
    private final UsernamePasswordAuthenticationToken admin = new UsernamePasswordAuthenticationToken(
            "u1", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    @BeforeEach void setup() {
        client = MongoClients.create("mongodb://127.0.0.1:37941/?directConnection=true&replicaSet=localTest&serverSelectionTimeoutMS=5000");
        var hello = client.getDatabase("admin").runCommand(new Document("hello",1));
        assertEquals("localTest", hello.getString("setName"));
        assertEquals(List.of("localhost:37941"), hello.get("hosts"));
        database = "ntou_trade_it_" + UUID.randomUUID().toString().replace("-", "");
        var factory = new SimpleMongoClientDatabaseFactory(client,database);
        manager = new MongoTransactionManager(factory);
        tx = new TransactionTemplate(manager);
        db = new MongoTemplate(factory);
        db.getCollection("product_images").insertOne(new Document("_id", "fixture"));
        members = new MemberRepository(db);
        for (long i=1; i<=4; i++) db.insert(new MemberRepository.Member(i,"u"+i,"會員"+i,"hash",null,null));
        db.insert(new MemberRepository.Role(1,"ADMIN",Instant.now(),"test"));
        new TradingStartup(db,manager).run(null);
        var repos = new MongoRepositoryFactory(db);
        ProductRepository repo = repos.getRepository(ProductRepository.class);
        products = new ProductService(repo,null,db,null, null);
        auctions = new AuctionService(repo,db,mock(NotificationService.class),mock(AuctionStreamService.class));
        var shipping = mock(SellerShippingSettingsService.class);
        when(shipping.getFees(anyLong())).thenReturn(Map.of("meet",0));
        var validator = new OrderShippingInfoValidator();
        awards = new AwardCheckout(db,members,shipping,validator);
        var submissions = repos.getRepository(OrderSubmissionRepository.class);
        orders = new OrderCreationService(new OrderCheckoutPreparationService(new OrderCheckoutValidator(repo),
                validator,repo,shipping), new OrderInventoryService(db),repos.getRepository(OrderRepository.class),
                members,new OrderSubmissionService(submissions,db),submissions,
                repos.getRepository(OrderNotificationOutboxRepository.class),mock(CartOrderSyncService.class));
    }

    @AfterEach void close() {
        if (client != null) {
            try { if (database != null) client.getDatabase(database).drop(); }
            finally { client.close(); }
        }
    }

    private void suspend(long id) {
        tx.executeWithoutResult(t -> {
            ListingSuspension.freeze(db,id);
            db.save(TradingStatus.active(id).change("SUSPEND",1,"case","理由",Instant.now().plusSeconds(1)));
        });
    }

    private void restore(long id) {
        var service = new ReportService(db,members,new ReportEligibilityService(db));
        tx.execute(t -> service.restore(admin,id,new ReportService.Restore("復權",1L)));
    }

    private Product direct(long id) {
        return tx.execute(t -> products.createProduct(id,"direct","書","",List.of("meet"),"/api/products/images/fixture",
                List.of("書"),100,1,null,null,null,null));
    }

    @Test void listingRulesAndDefaults() {
        var end = Instant.now().plusSeconds(7200);
        var image = "/api/products/images/fixture";
        var shipping = List.of("meet");
        var tags = List.of("書");
        assertThrows(ResponseStatusException.class, () -> products.createProduct(3L, "direct",
                "書", "", shipping, "", tags, 0, 1, null, null, null, null));
        assertThrows(ResponseStatusException.class, () -> products.createProduct(3L, "auction",
                "書", "說明", shipping, null, tags, null, null, 1, 1, end, 0));
        assertThrows(ResponseStatusException.class, () -> products.createProduct(3L, "auction",
                "書", "  ", shipping, image, tags, null, null, 1, 1, end, 0));
        assertThrows(ResponseStatusException.class, () -> products.createProduct(3L, "auction",
                "書", "說明", shipping, image, tags, null, null, 0, 1, end, 0));
        var saved = tx.execute(t -> products.createProduct(3L, "auction",
                "書", "說明", shipping, image, tags, null, null, 1, 1, end, null));
        assertEquals(30, saved.getRestrictedMinutes());
        assertNotNull(db.findById(saved.getId(), Product.class).getStartTime());
        var unrestricted = tx.execute(t -> products.createProduct(3L, "auction",
                "書", "說明", shipping, image, tags, null, null, 1, 1, end, 0));
        assertEquals(0, unrestricted.getRestrictedMinutes());
    }

    @Test void priceDropNotifiesOnlyFollowersOnce() {
        var id = direct(3).getId();
        follow(2, id);
        for (int price : List.of(120, 0, 0)) {
            tx.execute(t -> products.updateDirectProduct(id, 3L, "書", "", List.of("meet"),
                    null, List.of("書"), price, 1));
        }
        var notices = db.find(query(where("type").is("PRICE_DROP")), Notification.class);
        assertEquals(1, notices.size());
        assertEquals(2L, notices.get(0).getRecipientId());
        assertEquals(id, notices.get(0).getTargetId());
    }

    private void follow(long member, String id) {
        db.insert(new ProductFollow(ProductFollow.key(member, id), member, id, Instant.now()));
    }

    @Test void resettingCancelledRoundPreservesParticipantsAndLegacyRules() {
        var history = new MyAuctionsController(db, members);
        String id = auction(3).getId();
        tx.execute(t -> auctions.placeBid(id, 2L, 110));
        db.updateFirst(query(where("_id").is(id)), new Update().set("status", "delisted")
                .set("auctionClosed", true).unset("strictListing").unset("startTime"), Product.class);
        var reset = tx.execute(t -> products.updateProduct(id, 3L, "新場次", "", List.of("meet"),
                null, List.of("書"), null, null, 0, 10, Instant.now().plusSeconds(3600), 0));
        assertTrue(reset.getParticipantIds().isEmpty());
        var entries = history.list(buyer);
        assertEquals(1, entries.size());
        assertEquals("書", entries.get(0).name());
        assertFalse(entries.get(0).available());
    }

    @Test void heldAuctionCannotBeDeletedAndCancelledAuctionKeepsHistory() {
        var history = new MyAuctionsController(db, members);
        var deletion = new ProductDeletionService(db, mock(ProductCatalogStreamService.class),
                mock(DirectProductStreamService.class), mock(AuctionStreamService.class));
        String id = auction(3).getId();
        tx.execute(t -> auctions.placeBid(id, 2L, 110));
        suspend(2);
        var blocked = assertThrows(ResponseStatusException.class,
                () -> tx.executeWithoutResult(t -> deletion.deleteProduct(id, 3L)));
        assertEquals(409, blocked.getStatusCode().value());
        assertEquals("active", history.list(buyer).get(0).state());
        db.updateFirst(query(where("_id").is(id)), new Update().set("auctionHold", false), Product.class);
        tx.executeWithoutResult(t -> deletion.deleteProduct(id, 3L));
        assertNull(db.findById(id, Product.class));
        var past = history.list(buyer);
        assertEquals(1, past.size());
        assertEquals("lost", past.get(0).state());
        assertFalse(past.get(0).available());
        assertEquals(110, past.get(0).price());
        var details = new ProductHistoryController(db, members);
        var archive = past.get(0).archiveId();
        assertNotNull(archive);
        db.remove(query(where("_id").is(ProductFollow.key(2, id))), ProductFollow.class);
        assertEquals(110, details.read(id, archive, buyer).currentPrice());
        assertEquals("會員3", details.read(id, archive, admin).sellerName());
        assertEquals("已刪除", details.read(id, archive, new UsernamePasswordAuthenticationToken("u3", null)).result());
        assertThrows(ResponseStatusException.class, () -> details.read("other", archive, buyer));
        assertThrows(ResponseStatusException.class, () -> details.read(id, archive,
                new UsernamePasswordAuthenticationToken("u4", null)));
    }

    @Test void historyOnlyShowsParticipationAndUsesOfficialAward() {
        var history = new MyAuctionsController(db, members);
        var item = auction(3);
        String id = item.getId();
        follow(2, id);
        assertTrue(history.list(buyer).isEmpty());
        tx.execute(t -> auctions.placeBid(id, 2L, 110));
        assertEquals("active", history.list(buyer).get(0).state());
        tx.execute(t -> auctions.placeBid(id, 4L, 120));
        db.updateFirst(query(where("_id").is(id)), new Update().set("endTime", Instant.now().minusSeconds(5)), Product.class);
        tx.execute(t -> auctions.settleIfExpired(db.findById(id, Product.class)));
        assertEquals("lost", history.list(buyer).get(0).state());
        var winner = new UsernamePasswordAuthenticationToken("u4", null);
        assertEquals("won", history.list(winner).get(0).state());
        assertTrue(history.list(new UsernamePasswordAuthenticationToken("u3", null)).isEmpty());
    }

    @Test void firstBidFollowsAndNotificationsAreDistinct() {
        String id = auction(3).getId();
        follow(4, id);
        String key = ProductFollow.key(2, id);
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> auctions.placeBid(id, 2L, 100)));
        assertNull(db.findById(key, ProductFollow.class));
        tx.execute(t -> auctions.placeBid(id, 2L, 110));
        assertNotNull(db.findById(key, ProductFollow.class));
        assertEquals(1, db.count(query(where("type").is("BID_UPDATED").and("recipientId").is(4L)), Notification.class));
        tx.execute(t -> auctions.placeBid(id, 4L, 120));
        var outbid = db.find(query(where("type").is("BID_UPDATED").and("recipientId").is(2L)), Notification.class);
        assertEquals(1, outbid.size());
        assertEquals("你的出價已被超越", outbid.get(0).getTitle());
        db.remove(query(where("_id").is(key)), ProductFollow.class);
        tx.execute(t -> auctions.placeBid(id, 2L, 130));
        assertNull(db.findById(key, ProductFollow.class));
    }

    @Test void republishOnceWithIndependentIdAndRollback() {
        var old = auction(3).getId();
        follow(2, old);
        var end = Instant.now().plusSeconds(3600);
        var valid = new ProductController.CreateProductRequest("auction", "新版", "說明", List.of("meet"),
                "/api/products/images/fixture", List.of("書"), "selling", null, null, 100, 10, end, 0);
        var invalid = new ProductController.CreateProductRequest("auction", "新版", "", List.of("meet"),
                "/api/products/images/fixture", List.of("書"), "selling", null, null, 100, 10, end, 0);
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> products.republish(old, 3L, valid)));
        assertEquals("delisted", expire(old).getStatus());
        var details = new ProductHistoryController(db, members);
        assertEquals("書", details.read(old, null, buyer).name());
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> products.republish(old, 2L, valid)));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> products.republish(old, 3L, invalid)));
        assertFalse(db.findById(old, Product.class).isRepublished());
        var copy = tx.execute(t -> products.republish(old, 3L, valid));
        assertNotEquals(old, copy.getId());
        assertEquals(0, copy.getRestrictedMinutes());
        assertTrue(db.findById(old, Product.class).isRepublished());
        assertNotNull(db.findById(ProductFollow.key(2, old), ProductFollow.class));
        assertNull(db.findById(ProductFollow.key(2, copy.getId()), ProductFollow.class));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> products.republish(old, 3L, valid)));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t ->
                products.changeStatus(old, 3L, "delisted", "selling")));
    }

    private Product auction(long seller) {
        return db.insert(Product.createAuction(seller,"書","",List.of("meet"),"",List.of("書"),
                100,10,Instant.now().plusSeconds(600),0));
    }

    private Product expire(String id) {
        db.updateFirst(query(where("_id").is(id)),new Update().set("endTime",Instant.now().minusSeconds(10)),Product.class);
        return tx.execute(t -> auctions.settleIfExpired(db.findById(id,Product.class)));
    }

    private String won() {
        String id = auction(3).getId();
        tx.execute(t -> auctions.placeBid(id,2L,110));
        assertEquals("sold",expire(id).getStatus());
        return id;
    }

    private Order purchase(String id) {
        String key = UUID.randomUUID().toString();
        var group = new CreateOrderRequest.Group(List.of(new CreateOrderRequest.Item(id,1,100)),"meet",meet,0);
        orders.registerCheckoutAttempt(2L,key);
        return tx.execute(t -> orders.createOrders(new CreateOrderRequest(List.of(group)),2L,"買家",key)).get(0);
    }

    @Test void mixedSellersCheckAllPermissionsBeforeStockChanges() {
        var first = direct(3);
        var second = direct(4);
        // 模擬 PR 1 留下的停權狀態，商品尚未批次下架。
        db.save(TradingStatus.active(4).change("SUSPEND",1,"case","理由",Instant.now()));
        var groups = List.of(first,second).stream().map(p -> new CreateOrderRequest.Group(
                List.of(new CreateOrderRequest.Item(p.getId(),1,100)),"meet",meet,0)).toList();
        String key = UUID.randomUUID().toString();
        orders.registerCheckoutAttempt(2L,key);
        var denied = assertThrows(ResponseStatusException.class, () -> tx.execute(t ->
                orders.createOrders(new CreateOrderRequest(groups),2L,"買家",key)));
        assertEquals(403,denied.getStatusCode().value());
        assertEquals(0,db.count(new Query(),Order.class));
        for (Product p : List.of(first,second)) assertEquals(1,db.findById(p.getId(),Product.class).getQuantity());
    }

    @Test void suspensionAndNewTransactionCannotBothCommitFromSameSnapshot() throws Exception {
        // 兩個交易均先讀取正常狀態，再競爭同一會員寫入，必須有一個回滾。
        TradingGuard.touch(db,2);
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.function.Function<Boolean,Boolean> attempt = suspension -> {
                try {
                    tx.executeWithoutResult(t -> {
                        assertFalse(members.isSuspended(2));
                        try { barrier.await(5,java.util.concurrent.TimeUnit.SECONDS); }
                        catch (Exception ex) { throw new AssertionError(ex); }
                        if (suspension) suspend(2);
                        else direct(2);
                    });
                    return true;
                } catch (org.springframework.dao.DataAccessException ex) {
                    return false;
                }
            };
            var a = pool.submit(() -> attempt.apply(true));
            var b = pool.submit(() -> attempt.apply(false));
            assertNotEquals(a.get(10,java.util.concurrent.TimeUnit.SECONDS),b.get(10,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(members.isSuspended(2) ? 0 : 1, db.count(query(where("sellerId").is(2L)), Product.class));
        } finally { pool.shutdownNow(); }
    }

    @Test void suspendedBuyerAndManualRestore() {
        var p = direct(3);
        var a = auction(3);
        suspend(2);
        assertThrows(ResponseStatusException.class, () -> direct(2));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> auctions.placeBid(a.getId(),2L,110)));
        assertThrows(ResponseStatusException.class, () -> purchase(p.getId()));
        assertEquals(1, db.findById(p.getId(),Product.class).getQuantity());
        restore(2);
        assertNotNull(direct(2));
        assertEquals(110,tx.execute(t -> auctions.placeBid(a.getId(),2L,110)).getCurrentPrice());
        assertNotNull(purchase(p.getId()).getId());
    }

    @Test void sellerCancellationAndManualRelist() {
        var a = auction(3);
        tx.execute(t -> auctions.placeBid(a.getId(),2L,110));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t ->
                products.changeStatus(a.getId(),3L,"selling","delisted")));
        var p = direct(3);
        var other = direct(3);
        var order = purchase(p.getId());
        suspend(3);
        assertThrows(ResponseStatusException.class, () -> purchase(other.getId()));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t ->
                products.changeStatus(other.getId(),3L,"delisted","selling")));
        assertEquals("delisted",expire(a.getId()).getStatus());
        assertNull(db.findById(a.getId(),AuctionAward.class));
        var cancel = new OrderCancellationService(db);
        tx.execute(t -> cancel.cancelOrder(order.getId(),2L,"協議取消"));
        tx.execute(t -> cancel.respondCancellation(order.getId(),3L,"approve"));
        assertEquals("delisted",db.findById(p.getId(),Product.class).getStatus());
        restore(3);
        assertEquals("delisted",db.findById(other.getId(),Product.class).getStatus());
        tx.execute(t -> products.changeStatus(other.getId(),3L,"delisted","selling"));
        assertNotNull(purchase(other.getId()));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t ->
                products.changeStatus(a.getId(),3L,"delisted","selling")));
    }

    @Test void highestBidderRequiresManualCancellation() {
        var a = auction(3);
        tx.execute(t -> auctions.placeBid(a.getId(),2L,110));
        suspend(2);
        var holds = new AuctionHoldController(db,new ReportService(db,members,new ReportEligibilityService(db)));
        assertEquals(1,holds.list(admin).size());
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> auctions.placeBid(a.getId(),4L,120)));
        expire(a.getId());
        assertEquals(0,tx.execute(t -> auctions.settleExpiredAuctions()).intValue());
        tx.execute(t -> holds.cancel(admin,a.getId(),new AuctionHoldController.Reason("已確認")));
        assertTrue(holds.list(admin).isEmpty());
        assertNull(db.findById(a.getId(),AuctionAward.class));
    }

    @Test void awardIsBoundToWinnerPriceAndTimeAndCanOnlyBeUsedOnce() {
        String id = won();
        var outsider = new UsernamePasswordAuthenticationToken("u4",null);
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> awards.checkout(outsider,id,request)));
        assertThrows(ResponseStatusException.class, () -> tx.execute(t ->
                awards.checkout(buyer,id,new AwardCheckout.Request("meet",meet,0,1))));
        suspend(2);
        suspend(3);
        var order = tx.execute(t -> awards.checkout(buyer,id,request));
        assertEquals(order.getId(),awards.quote(buyer,id).orderId());
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> awards.checkout(buyer,id,request)));
        var lifecycle = new OrderStatusService(db);
        lifecycle.confirmPayment(order.getId(),3L);
        assertEquals("completed", lifecycle.shipOrder(order.getId(),3L,null).getStatus());
        assertThrows(ResponseStatusException.class, () -> lifecycle.completeOrder(order.getId(),2L));
    }

    @Test void lateAwardAndLegacySoldCannotBypassSuspension() {
        String id = won();
        suspend(2);
        db.updateFirst(query(where("_id").is(id)),new Update().set("awardedAt",Instant.now().plusSeconds(30)),AuctionAward.class);
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> awards.checkout(buyer,id,request)));
        db.remove(query(where("_id").is(id)),AuctionAward.class);
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> awards.checkout(buyer,id,request)));
    }

    @Test void overdueIsOnlyReportedAndDoesNotBlockFulfilment() {
        String id = won();
        var worker = new AwardDeadline(db,manager);
        worker.check();
        assertEquals(0,db.count(new Query(),Report.class));
        db.updateFirst(query(where("_id").is(id)),new Update().set("awardedAt",Instant.now().minusSeconds(72*3600+1)),AuctionAward.class);
        worker.check();
        worker.check();
        assertEquals(1,db.count(new Query(),Report.class));
        assertEquals("PENDING",db.findById("deadline-"+id,Report.class).status());
        assertFalse(members.isSuspended(2));
        var order = tx.execute(t -> awards.checkout(buyer,id,request));
        var cancel = new OrderCancellationService(db);
        tx.execute(t -> cancel.cancelOrder(order.getId(),2L,"協議取消"));
        tx.execute(t -> cancel.respondCancellation(order.getId(),3L,"approve"));
        assertEquals("sold",db.findById(id,Product.class).getStatus());
        assertThrows(ResponseStatusException.class, () -> tx.execute(t -> awards.checkout(buyer,id,request)));
    }
}
