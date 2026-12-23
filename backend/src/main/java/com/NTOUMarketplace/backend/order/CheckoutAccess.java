package com.NTOUMarketplace.backend.order;

import com.NTOUMarketplace.backend.auth.MemberRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 試算、預覽與正式建單共用。只有正式建單可寫入交易保護紀錄。 */
final class CheckoutAccess {
    private CheckoutAccess() {}

    static void check(MemberRepository members, CreateOrderRequest request, long buyer,
                      long member, boolean committing) {
        if (!members.isSuspended(member)) {
            if (committing) members.requireTrading(member);
            return;
        }
        if (request != null && request.groups() != null && request.groups().size() == 1) {
            var group = request.groups().get(0);
            if (group != null && group.items() != null && group.items().size() == 1) {
                var item = group.items().get(0);
                if (item != null && Integer.valueOf(1).equals(item.quantity())
                        && members.hasPriorAward(member, buyer, item.productId(), committing)) {
                    return;
                }
            }
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "交易停權期間僅可履行停權前的得標資格");
    }
}
