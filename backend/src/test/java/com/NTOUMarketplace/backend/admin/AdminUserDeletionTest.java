package com.NTOUMarketplace.backend.admin;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import com.NTOUMarketplace.backend.cart.Cart;
import com.NTOUMarketplace.backend.message.Message;
import com.NTOUMarketplace.backend.moderation.DisciplinaryAction;
import com.NTOUMarketplace.backend.moderation.TradingStatus;
import com.NTOUMarketplace.backend.notification.Notification;
import com.NTOUMarketplace.backend.order.Order;
import com.NTOUMarketplace.backend.order.OrderNotificationOutbox;
import com.NTOUMarketplace.backend.order.OrderSubmission;
import com.NTOUMarketplace.backend.order.SellerShippingSettings;
import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;
import com.NTOUMarketplace.backend.product.ProductImage;
import com.NTOUMarketplace.backend.report.Report;
import com.NTOUMarketplace.backend.review.Review;
import com.NTOUMarketplace.backend.tracking.ProductFollow;
import com.mongodb.client.result.DeleteResult;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminUserDeletionTest {

    private final MongoTemplate db = mock(MongoTemplate.class);
    private final MemberRepository members = mock(MemberRepository.class);
    private final AdminUserDeletionService service = new AdminUserDeletionService(db, members);

    @BeforeEach
    void setup() {
        when(members.findById(1L)).thenReturn(Optional.of(
                new MemberRepository.Member(1L, "admin", "管理員", "hash", null, null)));
        when(members.isAdmin(1L)).thenReturn(true);
        when(members.findById(2L)).thenReturn(Optional.of(
                new MemberRepository.Member(2L, "student", "同學", "hash", "011@mail.ntou.edu.tw", "011@mail.ntou.edu.tw")));
        when(members.isAdmin(2L)).thenReturn(false);
    }

    @Test
    void cannotDeleteAdminOrSelfOrMissingMember() {
        when(members.findById(99L)).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> service.deleteMemberCascade(1L, 99L)).getStatusCode().value());

        when(members.findById(3L)).thenReturn(Optional.of(
                new MemberRepository.Member(3L, "admin2", "管理員2", "hash", null, null)));
        when(members.isAdmin(3L)).thenReturn(true);

        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.deleteMemberCascade(1L, 1L)).getStatusCode().value());
        assertEquals(403, assertThrows(ResponseStatusException.class,
                () -> service.deleteMemberCascade(1L, 3L)).getStatusCode().value());
        verify(db, never()).remove(any(Query.class), any(Class.class));
    }

    @Test
    void deleteMemberCascadeRemovesAllRelatedCollections() {
        Product owned = mock(Product.class);
        when(owned.getId()).thenReturn("prod-1");
        Order order = mock(Order.class);
        when(order.getId()).thenReturn("ord-1");

        ProductImage unusedImg = mock(ProductImage.class);
        when(unusedImg.getId()).thenReturn("img-unused");
        ProductImage sharedImg = mock(ProductImage.class);
        when(sharedImg.getId()).thenReturn("img-shared");
        Product otherProduct = mock(Product.class);
        when(otherProduct.getImage()).thenReturn("/api/products/images/img-shared");

        when(db.find(any(Query.class), eq(Product.class)))
                .thenReturn(List.of(owned))
                .thenReturn(List.of(otherProduct));
        when(db.find(any(Query.class), eq(Order.class))).thenReturn(List.of(order));
        when(db.find(any(Query.class), eq(ProductImage.class))).thenReturn(List.of(unusedImg, sharedImg));

        when(db.remove(any(Query.class), any(Class.class))).thenReturn(DeleteResult.acknowledged(1L));

        var summary = service.deleteMemberCascade(1L, 2L);
        assertEquals(2L, summary.memberId());
        assertEquals("student", summary.account());
        assertEquals(1L, summary.deletedCounts().get("products"));
        assertEquals(1L, summary.deletedCounts().get("product_images"));
        assertEquals(1L, summary.deletedCounts().get("orders"));
        assertEquals(1L, summary.deletedCounts().get("notifications"));
        assertEquals(1L, summary.deletedCounts().get("seller_shipping_settings"));
        assertEquals(1L, summary.deletedCounts().get("members"));

        verify(db).updateMulti(any(Query.class), any(Update.class), eq(Product.class));
        verify(db).updateMulti(any(Query.class), any(Update.class), eq(Cart.class));
        verify(db).remove(any(Query.class), eq(Product.class));
        verify(db).remove(any(Query.class), eq(ProductImage.class));
        verify(db).remove(any(Query.class), eq(AuctionAward.class));
        verify(db).remove(any(Query.class), eq(Order.class));
        verify(db).remove(any(Query.class), eq(OrderSubmission.class));
        verify(db).remove(any(Query.class), eq(OrderNotificationOutbox.class));
        verify(db).remove(any(Query.class), eq(Cart.class));
        verify(db).remove(any(Query.class), eq(ProductFollow.class));
        verify(db).remove(any(Query.class), eq(Review.class));
        verify(db).remove(any(Query.class), eq(Report.class));
        verify(db).remove(any(Query.class), eq(Notification.class));
        verify(db).remove(any(Query.class), eq(Message.class));
        verify(db).remove(any(Query.class), eq(SellerShippingSettings.class));
        verify(db).remove(any(Query.class), eq(DisciplinaryAction.class));
        verify(db).remove(any(Query.class), eq(TradingStatus.class));
        verify(db).remove(any(Query.class), eq(MemberRepository.Role.class));
        verify(db).remove(any(Query.class), eq(MemberRepository.Member.class));
    }

    @Test
    void featureFlagDisablesBeansWhenFalse() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(MongoTemplate.class, () -> db)
                .withBean(MemberRepository.class, () -> members)
                .withUserConfiguration(AdminUserDeletionService.class, AdminUserDeletionController.class);

        runner.withPropertyValues("app.admin.user-deletion.enabled=false").run(ctx -> {
            assertFalse(ctx.containsBean("adminUserDeletionService"));
            assertFalse(ctx.containsBean("adminUserDeletionController"));
        });

        runner.withPropertyValues("app.admin.user-deletion.enabled=true").run(ctx -> {
            assertTrue(ctx.containsBean("adminUserDeletionService"));
            assertTrue(ctx.containsBean("adminUserDeletionController"));
        });
    }
}
