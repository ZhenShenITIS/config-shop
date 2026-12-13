package tg.configshop.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tg.configshop.model.Referral;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReferralRepository extends JpaRepository<Referral, UUID> {
    Optional<Referral> findByReferral_Id(UUID referralId);

    @Query(value = """
        WITH RECURSIVE ancestors AS (
            SELECT referrer_id
            FROM referrals
            WHERE referral_id = :potentialReferrerId

            UNION

            SELECT r.referrer_id
            FROM referrals r
            INNER JOIN ancestors a ON r.referral_id = a.referrer_id
        )
        SELECT COUNT(*) > 0
        FROM ancestors
        WHERE referrer_id = :accountId
        """, nativeQuery = true)
    boolean isAccountAncestorOf(@Param("accountId") UUID accountId,
                             @Param("potentialReferrerId") UUID potentialReferrerId);

    @Modifying
    @Query(value = "LOCK TABLE referrals IN SHARE ROW EXCLUSIVE MODE", nativeQuery = true)
    void lockTree();

    interface LevelTotals {
        int getLvl();
        long getMembers();
        long getEarned();
    }

    @Query(value = """
        WITH RECURSIVE tree(id, lvl) AS (
            SELECT referral_id, 1 FROM referrals WHERE referrer_id = :owner
            UNION ALL
            SELECT r.referral_id, t.lvl + 1 FROM tree t JOIN referrals r ON r.referrer_id = t.id
            WHERE t.lvl < 3
        ), members AS (
            SELECT lvl, count(*) AS total FROM tree GROUP BY lvl
        ), rewards AS (
            SELECT coalesce(u.referral_level, t.lvl) AS lvl, sum(u.value) AS total
            FROM top_ups u LEFT JOIN tree t ON u.referral_level IS NULL AND u.referral_id = t.id
            WHERE u.account_id = :owner AND u.top_up_source = 'REFERRAL'
            GROUP BY coalesce(u.referral_level, t.lvl)
        )
        SELECT l.lvl AS lvl, coalesce(m.total, 0) AS members, coalesce(r.total, 0) AS earned
        FROM generate_series(1, 3) l(lvl)
        LEFT JOIN members m ON m.lvl = l.lvl LEFT JOIN rewards r ON r.lvl = l.lvl
        ORDER BY l.lvl
        """, nativeQuery = true)
    List<LevelTotals> totals(UUID owner);
}
