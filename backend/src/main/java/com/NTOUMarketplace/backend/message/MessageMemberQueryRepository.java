package com.NTOUMarketplace.backend.message;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import com.NTOUMarketplace.backend.auth.MemberRepository.Member;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

// 只查聊天需要的會員摘要，不讀取密碼與信箱
@Repository
public class MessageMemberQueryRepository {
    private final MongoTemplate mongo;

    public MessageMemberQueryRepository(MongoTemplate mongo) { this.mongo = mongo; }

    public Optional<MessageView.Peer> find(long id) {
        return findAll(List.of(id)).stream().findFirst();
    }

    public List<MessageView.Peer> findAll(Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        Query query = Query.query(Criteria.where("_id").in(ids));
        query.fields().include("_id").include("displayName");
        return mongo.find(query, Member.class).stream()
            .map(member -> new MessageView.Peer(member.id(), member.displayName())).toList();
    }
}
