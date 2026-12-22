package com.NTOUMarketplace.backend.auth;

import com.NTOUMarketplace.backend.moderation.TradingGuard;
import com.NTOUMarketplace.backend.moderation.TradingStatus;
import com.NTOUMarketplace.backend.product.AuctionAward;
import com.NTOUMarketplace.backend.product.Product;
import java.util.Objects;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import jakarta.annotation.PostConstruct;
import org.bson.Document;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.springframework.data.annotation.Id;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

@Repository
public class MemberRepository {
    private final MongoTemplate mongo;
    public MemberRepository(MongoTemplate mongo) { this.mongo = mongo; }

    @org.springframework.data.mongodb.core.mapping.Document(collection = "members")
    public record Member(@Id long id, String account, String displayName, String passwordHash,
                         String schoolEmail, String schoolEmailKey) {}

    @PostConstruct
    void ensureIndexes() {
        // Fail startup if existing data violates the same uniqueness constraint as H2.
        mongo.indexOps(Member.class).createIndex(new Index().on("account", Sort.Direction.ASC)
            .unique().named("members_account_unique"));
        // Older documents may already share an email. Only new registrations have a unique key.
        mongo.indexOps(Member.class).createIndex(new Index().on("schoolEmailKey", Sort.Direction.ASC)
            .unique().named("members_school_email_unique")
            .partial(PartialIndexFilter.of(new Document("schoolEmailKey", new Document("$type", "string")))));
    }

    @org.springframework.data.mongodb.core.mapping.Document("member_roles")
    public record Role(@Id long id, String role, java.time.Instant createdAt, String grantedBy) {}

    public boolean isAdmin(long id) {
        return mongo.exists(Query.query(Criteria.where("_id").is(id).and("role").is("ADMIN")), Role.class);
    }

    public void requireTrading(Long... ids) {
        com.NTOUMarketplace.backend.moderation.TradingGuard.requireActive(mongo, ids);
    }

    // 僅供停權會員履約。正式建單須在同一交易內與停權、復權操作互斥。
    public boolean hasPriorAward(long member, long buyer, String id, boolean committing) {
        if (member <= 0 || buyer <= 0 || id == null || id.isBlank()) return false;
        var award = mongo.findById(id, AuctionAward.class);
        if (award == null || !id.equals(award.id()) || award.buyerId() != buyer
                || award.sellerId() <= 0 || award.sellerId() == buyer
                || (member != buyer && member != award.sellerId())
                || award.orderId() != null || award.awardedAt() == null) return false;
        var state = mongo.findById(member, TradingStatus.class);
        if (state == null || !state.suspended() || state.suspendedAt() == null
                || !award.awardedAt().isBefore(state.suspendedAt())) return false;
        var product = mongo.findById(id, Product.class);
        if (product == null || !id.equals(product.getId()) || !"auction".equals(product.getType())
                || !"sold".equals(product.getStatus()) || product.isAuctionOrdered()
                || !Objects.equals(product.getHighestBidderId(), buyer)
                || !Objects.equals(product.getSellerId(), award.sellerId())
                || !Objects.equals(product.getCurrentPrice(), award.price())) return false;
        if (committing) TradingGuard.touch(mongo, member);
        return true;
    }

    public boolean isSuspended(long id) {
        return mongo.exists(Query.query(Criteria.where("_id").is(id).and("status").is("SUSPENDED")), "member_trading_status");
    }

    public Optional<Member> find(String account) {
        // The supplied account is a literal value, never parsed as a MongoDB query.
        return Optional.ofNullable(mongo.findOne(Query.query(Criteria.where("account").is(account)), Member.class));
    }


    // 透過會員 ID 查詢會員資料
    public Optional<Member> findById(long id) {
        return Optional.ofNullable(
                mongo.findById(id, Member.class)
        );
    }


    public boolean schoolEmailInUse(String schoolEmail) {
        // Also match accounts created before the unique key was introduced.
        var address = Pattern.compile("\\A" + Pattern.quote(schoolEmail) + "\\z",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return mongo.exists(Query.query(Criteria.where("schoolEmail").regex(address)), Member.class);
    }

    public void create(String account, String name, String hash) {
        create(account, name, hash, null);
    }

    public void create(String account, String name, String hash, String schoolEmail) {
        if (account == null || name == null || hash == null
                || account.length() > 100 || name.length() > 100 || hash.length() > 100) {
            throw new IllegalArgumentException("Member fields must be non-null and at most 100 characters");
        }
        String schoolEmailKey = schoolEmail == null ? null : schoolEmail.toLowerCase(Locale.ROOT);
        mongo.insert(new Member(nextId(), account, name, hash, schoolEmail, schoolEmailKey));
    }

    private long nextId() {
        // Atomic across processes. Gaps after failed inserts are intentional, as with SQL identities.
        var counters = mongo.getCollection("counters");
        var options = new FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER);
        Document counter;
        try {
            counter = counters.findOneAndUpdate(new Document("_id", "members"),
                new Document("$inc", new Document("value", 1L)), options);
        } catch (com.mongodb.MongoException ex) {
            // Two processes may race to create the first counter document.
            if (ex.getCode() != 11000) throw ex;
            counter = counters.findOneAndUpdate(new Document("_id", "members"),
                new Document("$inc", new Document("value", 1L)), options);
        }
        return ((Number) counter.get("value")).longValue();
    }
}
