package vn.worth;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class WorthTest {
    @Test void registryCoverageAndTotals() throws Exception {
        var ids = Files.readAllLines(Path.of("items-26.4.txt"));
        Map<String,Long> rates = new HashMap<>();
        for (String row : Files.readAllLines(Path.of("build/resources/main/prices.yml"))) {
            if (row.startsWith("#")) continue;
            String[] fields = row.split(": ");
            assertNull(rates.put(fields[0].replace("'", ""), Money.cents(fields[1])));
        }
        assertEquals(1686,rates.size());
        assertEquals(new HashSet<>(ids),rates.keySet());
        assertEquals("64",Money.format(64*rates.get("dirt")));
        assertEquals("6.4K",Money.format(64*rates.get("diamond")));
        assertEquals("1.1M",Money.format(110000000));
        assertEquals(0L,rates.get("command_block"));
        assertThrows(ArithmeticException.class,()->Money.cents("1.001"));
        assertThrows(IllegalArgumentException.class,()->Money.cents("-1"));
    }
    @Test void oneCloseWins() {
        var sale = new Settlement();
        assertEquals(1,IntStream.range(0,128).parallel().filter(i->sale.claim()).count());
    }
    @Test void onlyDefiniteRejectionRefunds() {
        var refunds = new AtomicInteger();
        assertTrue(Settlement.pay(()->true,refunds::incrementAndGet));
        assertEquals(0,refunds.get());
        assertFalse(Settlement.pay(()->false,refunds::incrementAndGet));
        assertEquals(1,refunds.get());
        assertThrows(IllegalStateException.class,()->Settlement.pay(()->{throw new IllegalStateException();},refunds::incrementAndGet));
        assertEquals(1,refunds.get());
    }
}
