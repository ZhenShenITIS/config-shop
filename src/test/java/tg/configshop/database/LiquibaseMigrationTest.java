package tg.configshop.database;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class LiquibaseMigrationTest {
    private static final String MASTER = "db/changelog/db.changelog-master.yaml";
    private static final String BASELINE = "db/changelog/db.changelog-baseline.yaml";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetDatabase() {
        dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP SCHEMA public CASCADE");
        jdbc.execute("CREATE SCHEMA public");
    }

    @Test
    void createsSchemaValidatesEntitiesAndDoesNotRepeatMigration() throws Exception {
        try (Liquibase liquibase = liquibase(MASTER)) {
            liquibase.update(new Contexts(), new LabelExpression());
            liquibase.update(new Contexts(), new LabelExpression());
        }

        assertEquals(43, jdbc.queryForObject("""
                SELECT count(*) FROM pg_tables WHERE schemaname = 'public'
                AND tablename NOT IN ('databasechangelog', 'databasechangeloglock')
                """, Integer.class));
        assertEquals(19, jdbc.queryForObject("SELECT count(*) FROM databasechangelog", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM bot_users", Integer.class));
        jdbc.update("INSERT INTO promo_codes (code, access_days) VALUES ('DAYS', 7)");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO promo_codes (code, amount, access_days) VALUES ('BOTH', 100, 7)"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO promo_codes (code, access_days) VALUES ('ZERO', 0)"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO promo_codes (code) VALUES ('MISSING')"));
        assertEntitiesMatchSchema();
        assertNotNull(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname='platega_payments_pending_idx'", String.class));
    }

    @Test
    void syncsExistingSchemaWithoutChangingDataAndUsesSameChangesetIdentity() throws Exception {
        createExistingSchema();
        jdbc.update("INSERT INTO promo_codes (code, amount) VALUES ('MIGRATION_TEST', 100)");

        try (Liquibase liquibase = liquibase(BASELINE)) {
            liquibase.changeLogSync(new Contexts(), new LabelExpression());
        }
        try (Liquibase liquibase = liquibase(MASTER)) {
            liquibase.update(new Contexts(), new LabelExpression());
        }

        assertEquals(19, jdbc.queryForObject("SELECT count(*) FROM databasechangelog", Integer.class));
        assertEquals("db/changelog/changes/001-initial-schema.sql",
                jdbc.queryForObject("SELECT filename FROM databasechangelog WHERE id='001-initial-schema'", String.class));
        assertEquals(100L, jdbc.queryForObject("SELECT amount FROM promo_codes", Long.class));
        assertEquals(2L, jdbc.queryForObject(
                "INSERT INTO old_promo_codes (code) VALUES ('AFTER_SYNC') RETURNING id", Long.class));
        assertNotNull(jdbc.queryForObject("INSERT INTO promo_codes(code,amount) VALUES ('NEW',100) RETURNING id", java.util.UUID.class));
        assertEntitiesMatchSchema();
    }

    @Test
    void upgradesAccountSchemaAndEnforcesWebAuthConstraints() throws Exception {
        try (Liquibase lb = liquibase(MASTER)) {
            lb.update(3, new Contexts(), new LabelExpression());
        }
        UUID accountId = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        jdbc.update("INSERT INTO bot_users(telegram_id,account_id) VALUES(?,?)", 42L, accountId);
        try (Liquibase lb = liquibase(MASTER)) {
            lb.update(new Contexts(), new LabelExpression());
            lb.update(new Contexts(), new LabelExpression());
        }
        assertEquals(accountId, jdbc.queryForObject("SELECT account_id FROM bot_users WHERE telegram_id=42", UUID.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM accounts", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM web_users", Integer.class));
        UUID userId = insertWebUser(accountId, "User@example.com");
        assertNull(jdbc.queryForObject("SELECT email_verified_at FROM web_users WHERE id=?", java.sql.Timestamp.class, userId));
        UUID otherAccount = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        assertThrows(DataIntegrityViolationException.class, () -> insertWebUser(otherAccount, "user@EXAMPLE.com"));
        assertThrows(DataIntegrityViolationException.class, () -> insertWebUser(accountId, "other@example.com"));
        assertThrows(DataIntegrityViolationException.class, () -> insertWebUser(null, "null@example.com"));
        assertThrows(DataIntegrityViolationException.class, () -> insertWebUser(UUID.randomUUID(), "missing@example.com"));

        UUID familyId = UUID.randomUUID();
        String hash = "a".repeat(64);
        UUID tokenId = jdbc.queryForObject("""
                INSERT INTO web_refresh_tokens(web_user_id,token_hash,family_id,expires_at)
                VALUES(?,?,?,now()+interval '1 day') RETURNING id
                """, UUID.class, userId, hash, familyId);
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO web_refresh_tokens(web_user_id,token_hash,family_id,expires_at)
                VALUES(?,?,?,now()+interval '1 day')
                """, userId, hash, familyId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO web_refresh_tokens(web_user_id,token_hash,family_id,expires_at)
                VALUES(?,?,?,now()+interval '1 day')
                """, UUID.randomUUID(), "b".repeat(64), familyId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE web_refresh_tokens SET expires_at=created_at WHERE id=?", tokenId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE web_refresh_tokens SET used_at=created_at-interval '1 second' WHERE id=?", tokenId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE web_refresh_tokens SET revoked_at=created_at-interval '1 second' WHERE id=?", tokenId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE web_refresh_tokens SET replaced_by_id=? WHERE id=?", UUID.randomUUID(), tokenId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE web_refresh_tokens SET replaced_by_id=id WHERE id=?", tokenId));
        assertEntitiesMatchSchema();
    }

    @Test
    void existingMultiSubscriptionsQueueOnlyOnceAndKeepOldestLink() throws Exception {
        try (var lb = liquibase(MASTER)) {
            lb.update(17, new Contexts(), new LabelExpression());
        }
        var paid = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        var trial = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        jdbc.update("""
                INSERT INTO remnawave_subscriptions(account_id, remnawave_id, created_at)
                VALUES (?, 1, now() - interval '1 day'), (?, 2, now()), (?, 3, now()),
                       (?, 4, now() - interval '1 day'), (?, 5, now())
                """, paid, paid, paid, trial, trial);
        jdbc.update("""
                INSERT INTO bot_users(telegram_id, account_id, preferred_subscription_id)
                SELECT 77, account_id, id FROM remnawave_subscriptions WHERE remnawave_id = 2
                """);
        jdbc.update("""
                WITH payment AS (
                    INSERT INTO platega_payments(provider_payment_id, account_id, amount, currency, status, payment_method)
                    VALUES ('old', ?, 100, 'RUB', 'CONFIRMED', 'SBPQR') RETURNING id, account_id
                )
                INSERT INTO top_ups(account_id, value, top_up_source, platega_id)
                SELECT account_id, 100, 'EXTERNAL', id FROM payment
                """, paid);
        try (var lb = liquibase(MASTER)) {
            lb.update(new Contexts(), new LabelExpression());
            lb.update(new Contexts(), new LabelExpression());
        }
        assertEquals(java.util.List.of(1L, 4L), jdbc.queryForList(
                "SELECT remnawave_id FROM remnawave_subscriptions WHERE NOT archived ORDER BY 1", Long.class));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT remnawave_id FROM remnawave_subscriptions s JOIN bot_users b ON s.id=b.preferred_subscription_id
                """, Long.class));
        assertEquals(java.util.List.of(true, true, false), jdbc.queryForList("""
                SELECT combine FROM subscription_merges m JOIN remnawave_subscriptions s ON s.id=m.source_id
                ORDER BY s.remnawave_id
                """, Boolean.class));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO remnawave_subscriptions(account_id, remnawave_id) VALUES (?, 6)", paid));
    }

    @Test
    void migratesReferralRewardsWithoutReplayingExistingUses() throws Exception {
        try (Liquibase lb = liquibase(MASTER)) {
            lb.update(16, new Contexts(), new LabelExpression());
        }
        UUID owner = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        UUID member = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        UUID code = jdbc.queryForObject("""
                INSERT INTO promo_codes(code, amount, current_uses, max_uses, is_referral, referrer_id)
                VALUES ('REF_abc', 100, 1, 10, true, ?) RETURNING id
                """, UUID.class, owner);
        jdbc.update("INSERT INTO promo_code_uses(account_id, promo_code_id) VALUES (?, ?)", member, code);
        jdbc.update("INSERT INTO referrals(referrer_id, referral_id) VALUES (?, ?)", owner, member);
        jdbc.update("INSERT INTO promo_codes(code, amount) VALUES ('REGULAR', 100)");
        try (Liquibase lb = liquibase(MASTER)) {
            lb.update(new Contexts(), new LabelExpression());
        }
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM promo_codes WHERE id=? AND referrer_id=? AND access_days=15
                AND type='REFERRAL' AND amount IS NULL AND current_uses=1 AND max_uses=10
                """, Integer.class, code, owner));
        assertEquals(100L, jdbc.queryForObject("SELECT amount FROM promo_codes WHERE code='REGULAR' AND type='REGULAR'", Long.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM promo_code_uses", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM referrals", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM subscription_changes", Integer.class));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO promo_codes(code, amount) VALUES ('ref_ABC', 100)"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE promo_codes SET access_days = 7 WHERE type='REFERRAL'"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE promo_codes SET type='ADVERTISING' WHERE id=?", code));
        jdbc.update("INSERT INTO promo_codes(code, type, access_days) VALUES ('AD1', 'ADVERTISING', 15)");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE promo_codes SET access_days = 14 WHERE type='ADVERTISING'"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO promo_codes(code, type, amount) VALUES ('AD2', 'ADVERTISING', 20)"));
    }

    @Test
    void upgradesExistingWebProfilesAndEnforcesConfirmationConstraints() throws Exception {
        try (Liquibase lb = liquibase(MASTER)) {
            lb.update(4, new Contexts(), new LabelExpression());
        }
        UUID accountId = jdbc.queryForObject("INSERT INTO accounts DEFAULT VALUES RETURNING id", UUID.class);
        UUID userId = insertWebUser(accountId, "user@example.com");
        try (Liquibase lb = liquibase(MASTER)) {
            lb.update(new Contexts(), new LabelExpression());
            lb.update(new Contexts(), new LabelExpression());
        }
        assertEquals(accountId, jdbc.queryForObject("SELECT account_id FROM web_users WHERE id=?", UUID.class, userId));
        UUID confirmationId = jdbc.queryForObject("""
                INSERT INTO email_confirmations(web_user_id,token_hash,expires_at)
                VALUES(?,?,now()+interval '1 day') RETURNING id
                """, UUID.class, userId, "a".repeat(64));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO email_confirmations(web_user_id,token_hash,expires_at)
                VALUES(?,?,now()+interval '1 day')
                """, userId, "a".repeat(64)));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE email_confirmations SET web_user_id=? WHERE id=?", UUID.randomUUID(), confirmationId));
        assertEquals(0, jdbc.queryForObject("select count(*) from information_schema.columns " +
                "where table_name = 'email_confirmations' and column_name = 'referrer_account_id'", Integer.class));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE email_confirmations SET expires_at=created_at WHERE id=?", confirmationId));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "UPDATE email_confirmations SET used_at=created_at-interval '1 second' WHERE id=?", confirmationId));
        assertEntitiesMatchSchema();
    }

    private UUID insertWebUser(UUID accountId, String email) {
        return jdbc.queryForObject("""
                INSERT INTO web_users(account_id,email,password_hash) VALUES(?,?,?) RETURNING id
                """, UUID.class, accountId, email, "{bcrypt}test");
    }

    @Test
    void refusesToInitializeExistingSchemaWithoutExplicitSync() throws Exception {
        createExistingSchema();
        try (Liquibase liquibase = liquibase(MASTER)) {
            assertThrows(LiquibaseException.class,
                    () -> liquibase.update(new Contexts(), new LabelExpression()));
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM databasechangelog", Integer.class));
        assertTrue(Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('public.bot_users') IS NOT NULL", Boolean.class)));
    }

    @Test
    void transfersHistoryAndReconcilesEveryBalanceWithPendingPaymentException() throws Exception {
        createExistingSchema();
        jdbc.execute("""
            INSERT INTO bot_users(id,balance,first_name,remnawave_uuid,remnawave_id,created_at)
            VALUES (10,1000,'Buyer','uuid10',100,'2026-01-01T00:00:00Z'),(20,50,'Referrer','uuid20',200,'2026-01-01T00:00:00Z');
            INSERT INTO referrals(referrer_id,referral_id) VALUES(20,10);
            INSERT INTO subscriptions(id,cost,name,duration_days,device_count) VALUES(1,300,'old tariff',30,2);
            INSERT INTO purchases(bot_user_id,paid_amount,purchase_type,subscription_id) VALUES(10,300,'SUBSCRIPTION',1);
            INSERT INTO purchases(bot_user_id,paid_amount,purchase_type,device_count) VALUES(10,50,'DEVICE',1);
            INSERT INTO purchases(bot_user_id,paid_amount,purchase_type,traffic_gb) VALUES(10,100,'TRAFFIC',10);
            INSERT INTO promo_codes(id,code,amount,current_uses,max_uses) VALUES(1,'CODE',100,1,10);
            INSERT INTO promo_code_uses(promo_code_id,bot_user_id) VALUES(1,10);
            INSERT INTO platega_payments(transaction_id,amount,currency,status,payment_method)
            VALUES ('paid',1000,'RUB','PENDING','SBPQR'),('pending',200,'RUB','PENDING','CardRu');
            INSERT INTO top_ups(bot_user_id,value,top_up_source,external_id) VALUES(10,1000,'EXTERNAL','paid'),(10,100,'PROMO_CODE','CODE');
            INSERT INTO top_ups(bot_user_id,value,top_up_source) VALUES(10,-20,'ADMIN');
            INSERT INTO top_ups(bot_user_id,value,top_up_source,referral_id) VALUES(20,40,'REFERRAL',10);
            INSERT INTO withdrawals(id,bot_user_id,amount,status,type,requisites) VALUES(123,10,100,'REJECTED','CARD','test');
            """);
        try (Liquibase lb = liquibase(BASELINE)) { lb.changeLogSync(new Contexts(), new LabelExpression()); }
        try (Liquibase lb = liquibase(MASTER)) { lb.update(new Contexts(), new LabelExpression()); lb.update(new Contexts(), new LabelExpression()); }
        assertEntitiesMatchSchema();
        assertEquals(2, jdbc.queryForObject("select count(*) from accounts", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from remnawave_subscriptions", Integer.class));
        assertEquals(1000L, jdbc.queryForObject("select sum(l.amount) from balance_log l join bot_users b on b.account_id=l.account_id where b.telegram_id=10", Long.class));
        assertEquals(50L, jdbc.queryForObject("select sum(l.amount) from balance_log l join bot_users b on b.account_id=l.account_id where b.telegram_id=20", Long.class));
        assertEquals(370L, jdbc.queryForObject("select correction from migration_report where reason='BALANCE_RECONCILIATION' and old_id='10'", Long.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from migration_report where old_id='pending' and reason='UNRESOLVED_OWNER_MANUAL_REVIEW'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from old_platega_payments where transaction_id='pending'", Integer.class));
        assertEquals(1, jdbc.queryForObject("select count(*) from platega_payments", Integer.class));
        assertEquals(30, jdbc.queryForObject("select sub_days from purchases where type='SUBSCRIPTION'", Integer.class));
        assertEquals(2, jdbc.queryForObject("select sub_devices from purchases where type='SUBSCRIPTION'", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from balance_log where withdrawal_id is not null", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from top_ups where reason='MIGRATION_BALANCE_ALIGNMENT'", Integer.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from information_schema.columns where table_name='bot_users' and column_name in ('balance','expire_at','remnawave_uuid')", Integer.class));
        assertNotNull(jdbc.queryForObject("select new_id from migration_id_map where entity='withdrawals' and old_id='123'", java.util.UUID.class));
    }

    @Test
    void rejectsInvalidSubscriptionWithoutPartialRenameOrDataLoss() throws Exception {
        createExistingSchema();
        jdbc.update("insert into bot_users(id,balance) values (10,100)");
        try (Liquibase lb = liquibase(BASELINE)) { lb.changeLogSync(new Contexts(), new LabelExpression()); }
        try (Liquibase lb = liquibase(MASTER)) {
            assertThrows(LiquibaseException.class, () -> lb.update(new Contexts(), new LabelExpression()));
        }
        assertEquals(100L, jdbc.queryForObject("select balance from bot_users where id=10", Long.class));
        assertNull(jdbc.queryForObject("select to_regclass('public.old_bot_users')", String.class));
    }

    @Test
    void rejectsFractionalHistoricalAmountBeforeNumericScaleCanRoundIt() throws Exception {
        createExistingSchema();
        jdbc.execute("""
            INSERT INTO bot_users(id,balance,remnawave_uuid) VALUES(10,100,'uuid');
            INSERT INTO platega_payments(transaction_id,amount,currency,status,payment_method)
                VALUES('precision',100.0001,'RUB','CONFIRMED','SBPQR');
            INSERT INTO top_ups(bot_user_id,value,top_up_source,external_id) VALUES(10,100,'EXTERNAL','precision');
            """);
        try (Liquibase lb = liquibase(BASELINE)) { lb.changeLogSync(new Contexts(), new LabelExpression()); }
        try (Liquibase lb = liquibase(MASTER)) {
            assertThrows(LiquibaseException.class, () -> lb.update(new Contexts(), new LabelExpression()));
        }
        assertNull(jdbc.queryForObject("select to_regclass('public.old_bot_users')", String.class));
        assertEquals(100L, jdbc.queryForObject("select balance from bot_users where id=10", Long.class));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "migration.dump", matches = ".+")
    void rehearsesMigrationOnSuppliedDumpInIsolatedPostgres() throws Exception {
        var dump = java.nio.file.Path.of(System.getProperty("migration.dump")).toAbsolutePath();
        assertTrue(java.nio.file.Files.isRegularFile(dump), "Dump file must exist");
        POSTGRES.copyFileToContainer(org.testcontainers.utility.MountableFile.forHostPath(dump), "/tmp/migration.dump");
        var restored = POSTGRES.execInContainer("pg_restore", "--clean", "--if-exists", "--no-owner", "--no-privileges",
                "--username", POSTGRES.getUsername(), "--dbname", POSTGRES.getDatabaseName(), "/tmp/migration.dump");
        assertEquals(0, restored.getExitCode(), "Restore must complete without errors");
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new org.springframework.core.io.FileSystemResource("docs/database/preflight.sql"));
        }
        System.out.println("Source payment inconsistencies: " + jdbc.queryForList("""
            select p.currency,p.status,count(*) as records,
                count(*) filter(where p.amount::numeric(20,2)<>t.value) as different_amount,
                count(*) filter(where p.amount::numeric(20,2)<>trunc(p.amount::numeric(20,2))) as fractional_amount
            from top_ups t join platega_payments p on p.transaction_id=t.external_id
            where t.top_up_source='EXTERNAL' and (p.currency<>'RUB' or p.amount::numeric(20,2)<>t.value or p.status<>'CONFIRMED')
            group by p.currency,p.status
            """));
        try (Liquibase lb = liquibase(BASELINE)) { lb.changeLogSync(new Contexts(), new LabelExpression()); }
        try (Liquibase lb = liquibase(MASTER)) { lb.update(new Contexts(), new LabelExpression()); }
        assertEntitiesMatchSchema();
        assertEquals(0, jdbc.queryForObject("""
            select count(*) from (
                select u.id from old_bot_users u join bot_users b on b.telegram_id=u.id
                left join balance_log l on l.account_id=b.account_id
                group by u.id,u.balance having coalesce(sum(l.amount),0)<>u.balance
            ) differences
            """, Integer.class));
        System.out.println("Legacy referral earnings outside the current three levels (RUB): " + jdbc.queryForObject("""
                WITH RECURSIVE tree(owner, member, lvl) AS (
                    SELECT referrer_id, referral_id, 1 FROM referrals
                    UNION ALL
                    SELECT t.owner, r.referral_id, t.lvl + 1 FROM tree t JOIN referrals r ON r.referrer_id=t.member
                    WHERE t.lvl < 3
                )
                SELECT coalesce(sum(u.value),0) FROM top_ups u WHERE u.top_up_source='REFERRAL'
                    AND u.referral_level IS NULL AND NOT EXISTS (
                        SELECT 1 FROM tree t WHERE t.owner=u.account_id AND t.member=u.referral_id)
                """, Long.class));
        System.out.println("Migration rehearsal: accounts=" + jdbc.queryForObject("select count(*) from accounts", Long.class)
                + ", corrections=" + jdbc.queryForObject("select count(*) from top_ups where reason='MIGRATION_BALANCE_ALIGNMENT'", Long.class)
                + ", manual_payments=" + jdbc.queryForObject("select count(*) from migration_report where reason='UNRESOLVED_OWNER_MANUAL_REVIEW'", Long.class));
    }

    private void createExistingSchema() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/changelog/changes/001-initial-schema.sql"));
        }
    }

    private Liquibase liquibase(String changelog) throws Exception {
        var database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(
                new JdbcConnection(dataSource.getConnection()));
        return new Liquibase(changelog, new ClassLoaderResourceAccessor(), database);
    }

    private void assertEntitiesMatchSchema() {
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setPackagesToScan("tg.configshop.model", "tg.configshop.external_api.pay");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of(
                "hibernate.hbm2ddl.auto", "validate",
                "hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl"));
        try {
            factory.afterPropertiesSet();
        } finally {
            factory.destroy();
        }
    }
}
