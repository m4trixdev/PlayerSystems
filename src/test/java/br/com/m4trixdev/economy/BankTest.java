package br.com.m4trixdev.economy;

import br.com.m4trixdev.api.economy.Transaction;
import br.com.m4trixdev.api.economy.TransactionResult;
import br.com.m4trixdev.api.economy.TransactionStatus;
import br.com.m4trixdev.api.economy.TransactionType;
import br.com.m4trixdev.storage.AccountRepository;
import br.com.m4trixdev.storage.Database;
import br.com.m4trixdev.storage.ProfileRepository;
import br.com.m4trixdev.support.MutableClock;
import br.com.m4trixdev.support.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BankTest {

    private static final BigDecimal STARTING = new BigDecimal("100.00");

    @TempDir
    Path directory;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private Database database;
    private ProfileRepository profiles;
    private Bank bank;

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        database = TestDatabase.open(directory, clock);
        profiles = new ProfileRepository(database);
        bank = new Bank(database, new AccountRepository(database), profiles,
                new CurrencyUnit("$", STARTING, new BigDecimal("1000.00")), clock);
        createProfile(alice, "Alice");
        createProfile(bob, "Bob");
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void playersWithoutAProfileHaveNoAccount() {
        UUID stranger = UUID.randomUUID();

        assertEquals(Optional.empty(), bank.balance(stranger).join());
        assertEquals(TransactionStatus.ACCOUNT_NOT_FOUND, bank.deposit(stranger, money("1"), "test").join().status());
        assertEquals(TransactionStatus.ACCOUNT_NOT_FOUND,
                bank.transfer(alice, stranger, money("1"), "test").join().status());
        assertBalance(alice, "100.00");
    }

    @Test
    void newAccountsStartWithTheConfiguredBalance() {
        assertBalance(alice, "100.00");
    }

    @Test
    void depositAndWithdrawUpdateTheBalance() {
        TransactionResult deposit = bank.deposit(alice, money("25.50"), "test").join();
        TransactionResult withdrawal = bank.withdraw(alice, money("0.50"), "test").join();

        assertEquals(TransactionResult.success(money("125.50")), deposit);
        assertEquals(TransactionResult.success(money("125.00")), withdrawal);
        assertBalance(alice, "125.00");
    }

    @Test
    void invalidAmountsAreRejectedWithoutTouchingTheDatabase() {
        for (String amount : List.of("0", "-1", "0.001", "1000.01")) {
            assertEquals(TransactionStatus.INVALID_AMOUNT, bank.deposit(alice, money(amount), "test").join().status());
        }
        assertEquals(List.of(), bank.history(alice, 10).join());
    }

    @Test
    void withdrawingMoreThanTheBalanceIsRejected() {
        assertEquals(TransactionStatus.INSUFFICIENT_FUNDS, bank.withdraw(alice, money("100.01"), "test").join().status());
        assertBalance(alice, "100.00");
    }

    @Test
    void depositsCannotExceedTheMaximumBalance() {
        assertEquals(TransactionStatus.BALANCE_LIMIT_EXCEEDED,
                bank.deposit(alice, money("900.01"), "test").join().status());
        assertEquals(TransactionResult.success(money("1000.00")), bank.deposit(alice, money("900"), "test").join());
    }

    @Test
    void transferMovesMoneyAtomically() {
        TransactionResult result = bank.transfer(alice, bob, money("40"), "gift").join();

        assertEquals(TransactionResult.success(money("60.00")), result);
        assertBalance(alice, "60.00");
        assertBalance(bob, "140.00");
    }

    @Test
    void rejectedTransferLeavesBothAccountsUnchanged() {
        bank.deposit(bob, money("900"), "test").join();

        assertEquals(TransactionStatus.BALANCE_LIMIT_EXCEEDED, bank.transfer(alice, bob, money("1"), "test").join().status());
        assertEquals(TransactionStatus.INSUFFICIENT_FUNDS, bank.transfer(alice, bob, money("500"), "test").join().status());
        assertEquals(TransactionStatus.SAME_ACCOUNT, bank.transfer(alice, alice, money("1"), "test").join().status());
        assertBalance(alice, "100.00");
        assertBalance(bob, "1000.00");
    }

    @Test
    void committedOperationsAreLoggedNewestFirst() {
        bank.deposit(alice, money("5"), "quest reward").join();
        clock.advance(Duration.ofSeconds(1));
        bank.transfer(alice, bob, money("3"), "pay command").join();
        bank.withdraw(alice, money("1000"), "rejected, not logged").join();

        List<Transaction> history = bank.history(alice, 10).join();

        assertEquals(2, history.size());
        Transaction transfer = history.getFirst();
        assertEquals(TransactionType.TRANSFER, transfer.type());
        assertEquals(Optional.of(alice), transfer.source());
        assertEquals(Optional.of(bob), transfer.target());
        assertEquals(money("3.00"), transfer.amount());
        assertEquals("pay command", transfer.reason());
        assertEquals(TransactionType.DEPOSIT, history.get(1).type());
        assertEquals(1, bank.history(bob, 10).join().size());
    }

    @Test
    void concurrentTransfersNeverCreateOrDestroyMoney() throws Exception {
        List<UUID> players = new ArrayList<>(List.of(alice, bob));
        for (int i = 0; i < 4; i++) {
            UUID id = UUID.randomUUID();
            createProfile(id, "Player" + i);
            players.add(id);
        }
        BigDecimal expectedTotal = STARTING.multiply(BigDecimal.valueOf(players.size()));

        ExecutorService callers = Executors.newFixedThreadPool(8);
        List<CompletableFuture<TransactionResult>> results = new ArrayList<>();
        Random random = new Random(42);
        for (int i = 0; i < 400; i++) {
            UUID from = players.get(random.nextInt(players.size()));
            UUID to = players.get(random.nextInt(players.size()));
            BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(6000), 2);
            results.add(CompletableFuture.supplyAsync(() -> bank.transfer(from, to, amount, "stress"), callers)
                    .thenCompose(future -> future));
        }
        CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)).join();
        callers.shutdown();

        BigDecimal total = BigDecimal.ZERO;
        for (UUID player : players) {
            BigDecimal balance = bank.balance(player).join().orElseThrow();
            assertTrue(balance.signum() >= 0, "balance went negative");
            total = total.add(balance);
        }
        assertEquals(expectedTotal, total);
        long succeeded = results.stream().filter(result -> result.join().isSuccess()).count();
        assertTrue(succeeded > 0);
    }

    private void createProfile(UUID id, String name) {
        database.transaction(() -> profiles.recordLogin(id, name, clock.instant())).join();
    }

    private void assertBalance(UUID player, String expected) {
        assertEquals(Optional.of(money(expected)), bank.balance(player).join());
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}
