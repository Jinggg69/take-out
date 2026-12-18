package com.junzhou.membership;

import static com.junzhou.membership.MembershipOperations.n;
import static com.junzhou.membership.MembershipOperations.s;
import static com.junzhou.membership.MembershipOperations.yuan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 在同一个商户和资产环境中读取资料。标签在分页后查询，避免一人多标签影响分页。 */
final class MemberProfileQuery {
    private static final String PROFILE = """
            select m.id, m.tenant_id, m.user_id, m.store_id, m.member_no, m.name, m.phone,
                   m.birthday, m.remark, m.status, m.version, m.create_time,
                   coalesce(mw.level_id, m.level_id) as level_id,
                   coalesce(ml.name, '普通会员') as level_name, coalesce(st.name, '') as store_name
            """;
    private static final String ASSETS = """
                 , mw.points - mw.points_held as points,
                   mw.principal - mw.principal_held as principal_balance,
                   mw.gift - mw.gift_held as gift_balance, mw.total_spent, mw.order_count
            """;
    private static final String FROM = """
             from member m
             left join member_wallet mw on mw.tenant_id=m.tenant_id and mw.member_id=m.id and mw.environment=?
             left join member_level ml on ml.tenant_id=m.tenant_id and ml.id=coalesce(mw.level_id,m.level_id)
             left join store st on st.tenant_id=m.tenant_id and st.id=m.store_id
             where m.tenant_id=?
            """;

    private final MembershipOperations members;
    private final boolean includeAssets;
    private final long tenantId;
    private final String environment;

    MemberProfileQuery(MembershipOperations members, boolean includeAssets) {
        this.members = members;
        this.includeAssets = includeAssets;
        this.tenantId = members.tenant();
        this.environment = members.env();
    }

    Map<String, Object> forUser(long userId) {
        return find(" and m.user_id=?", userId);
    }

    Map<String, Object> requireMember(long memberId) {
        Map<String, Object> member = find(" and m.id=?", memberId);
        if (member == null) {
            throw new IllegalArgumentException("会员不存在");
        }
        return member;
    }

    private Map<String, Object> find(String condition, long id) {
        Map<String, Object> row = members.one(columns() + FROM + condition, environment, tenantId, id);
        if (row == null) {
            return null;
        }
        Map<Long, Tags> tags = new LinkedHashMap<>();
        Map<String, Object> profile = display(row, tags);
        loadTags(tags);
        return profile;
    }

    Map<String, Object> page(String filters, List<Object> values, Map<String, String> query) {
        List<Object> args = new ArrayList<>();
        args.add(environment);
        args.add(tenantId);
        args.addAll(values);
        Map<Long, Tags> tags = new LinkedHashMap<>();
        Map<String, Object> page = members.queryPage(columns(), FROM + filters, " order by m.id desc",
                args, query, row -> display(row, tags));
        loadTags(tags);
        return page;
    }

    private String columns() {
        return includeAssets ? PROFILE + ASSETS : PROFILE;
    }

    private Map<String, Object> display(Map<String, Object> row, Map<Long, Tags> tagsByMember) {
        Map<String, Object> profile = members.camel(row);
        Tags tags = new Tags();
        tagsByMember.put(n(row, "id"), tags);
        profile.put("tagIds", tags.ids);
        profile.put("tagNames", tags.names);
        if (includeAssets) {
            long principal = n(row, "principal_balance");
            long gift = n(row, "gift_balance");
            profile.put("points", n(row, "points"));
            profile.put("principalBalance", yuan(principal));
            profile.put("giftBalance", yuan(gift));
            profile.put("balance", yuan(principal + gift));
            profile.put("totalSpent", yuan(n(row, "total_spent")));
            profile.put("orderCount", n(row, "order_count"));
        } else {
            String phone = s(row, "phone");
            profile.put("phone", phone.length() > 6
                    ? phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4) : "***");
        }
        return profile;
    }

    private void loadTags(Map<Long, Tags> tagsByMember) {
        if (tagsByMember.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", Collections.nCopies(tagsByMember.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(tenantId);
        args.addAll(tagsByMember.keySet());
        String sql = """
                select r.member_id, t.id, t.name from member_tag_relation r
                join member_tag t on t.tenant_id=r.tenant_id and t.id=r.tag_id
                where r.tenant_id=? and r.member_id in (%s) order by r.member_id,t.id
                """.formatted(placeholders);
        for (Map<String, Object> row : members.rows(sql, args.toArray())) {
            Tags tags = tagsByMember.get(n(row, "member_id"));
            tags.ids.add(s(row, "id"));
            tags.names.add(s(row, "name"));
        }
    }

    private static final class Tags {
        final List<String> ids = new ArrayList<>();
        final List<String> names = new ArrayList<>();
    }
}
