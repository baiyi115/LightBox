package com.natsu.lightbox.common.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Metaspace is the one JVM budget this application can genuinely exhaust: a
 * running instance holds ~19k classes once the AI and agent endpoints have been
 * exercised, which measured at ~90 MB. A deployment whose {@code
 * -XX:MaxMetaspaceSize} sits below that does not fail slowly — the JVM aborts
 * the whole process minutes into the first chat, and every request inside the
 * restart window fails.
 *
 * <p>This monitor makes that failure mode visible before users see it: it logs
 * the configured budget at startup, warns when the limit cannot hold the
 * measured class set, and exports {@code lightbox.jvm.metaspace.usage} so
 * Prometheus can alert on the same ratio.
 */
@Slf4j
@Component
public class JvmMemoryBudgetMonitor {

    /**
     * Below this the JVM cannot reliably hold this application's class set; a 96 MB cap is what
     * made production abort once the AI path loaded its classes.
     */
    static final long MIN_SOUND_LIMIT_BYTES = 128L * 1024 * 1024;

    static final double WARN_RATIO = 0.85;
    static final double CRITICAL_RATIO = 0.95;

    private static final int BAND_NORMAL = 0;
    private static final int BAND_WARN = 1;
    private static final int BAND_CRITICAL = 2;

    /** -1 when the JVM has no metaspace ceiling, i.e. it is limited only by RAM. */
    private final long limitBytes;

    private final AtomicInteger lastBand = new AtomicInteger(BAND_NORMAL);

    public JvmMemoryBudgetMonitor(@Autowired(required = false) MeterRegistry meterRegistry) {
        this.limitBytes = detectLimitBytes();
        if (meterRegistry != null) {
            Gauge.builder("lightbox.jvm.metaspace.usage", this, JvmMemoryBudgetMonitor::usageRatio)
                    .description("Used fraction of the JVM metaspace ceiling, or -1 when unlimited")
                    .register(meterRegistry);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logBudget() {
        long used = metaspaceUsedBytes();
        if (limitBytes <= 0) {
            log.warn(
                    "JVM metaspace has no ceiling and {} MB is already used; set -XX:MaxMetaspaceSize so the budget is visible",
                    mib(used));
            return;
        }
        long classes = ManagementFactory.getClassLoadingMXBean().getLoadedClassCount();
        if (limitBytes < MIN_SOUND_LIMIT_BYTES) {
            log.warn(
                    "JVM metaspace limit {} MB is below the {} MB this app needs ({} MB used, {} classes loaded);"
                            + " the process will abort with OutOfMemoryError: Metaspace once every endpoint has run",
                    mib(limitBytes),
                    mib(MIN_SOUND_LIMIT_BYTES),
                    mib(used),
                    classes);
            return;
        }
        log.info(
                "JVM metaspace budget: {} MB used of {} MB ({}), {} classes loaded",
                mib(used),
                mib(limitBytes),
                ratioText(used, limitBytes),
                classes);
    }

    @Scheduled(
            fixedDelayString = "${lightbox.monitor.metaspace-interval:5m}",
            initialDelayString = "${lightbox.monitor.metaspace-initial-delay:2m}")
    public void checkPressure() {
        if (limitBytes <= 0) {
            return;
        }
        long used = metaspaceUsedBytes();
        int band = bandOf(used, limitBytes);
        int previous = lastBand.getAndSet(band);
        if (band <= previous) {
            return;
        }
        if (band == BAND_CRITICAL) {
            log.error(
                    "JVM metaspace is {} full ({} MB of {} MB); raise -XX:MaxMetaspaceSize before the JVM aborts",
                    ratioText(used, limitBytes),
                    mib(used),
                    mib(limitBytes));
        } else {
            log.warn(
                    "JVM metaspace is {} full ({} MB of {} MB)",
                    ratioText(used, limitBytes),
                    mib(used),
                    mib(limitBytes));
        }
    }

    /** Fraction of the ceiling in use, or -1 when the JVM has none. */
    public double usageRatio() {
        return limitBytes <= 0 ? -1d : (double) metaspaceUsedBytes() / limitBytes;
    }

    static long metaspaceUsedBytes() {
        long used = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() != MemoryType.NON_HEAP) {
                continue;
            }
            String name = pool.getName();
            // The ceiling covers both pools: class metadata plus the compressed class space.
            if (name.startsWith("Metaspace") || name.startsWith("Compressed Class Space")) {
                used += pool.getUsage().getUsed();
            }
        }
        return used;
    }

    static long detectLimitBytes() {
        for (String argument : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (argument.startsWith("-XX:MaxMetaspaceSize=")) {
                return parseSize(argument.substring("-XX:MaxMetaspaceSize=".length()));
            }
        }
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if ("Metaspace".equals(pool.getName())) {
                long max = pool.getUsage().getMax();
                return max > 0 ? max : -1;
            }
        }
        return -1;
    }

    /** Parses a JVM memory option value ("192m", "1g", "1048576"); -1 when it is not a size. */
    static long parseSize(String value) {
        if (value == null || value.isBlank()) {
            return -1;
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        long multiplier = 1;
        if (text.endsWith("k")) {
            multiplier = 1024;
            text = text.substring(0, text.length() - 1);
        } else if (text.endsWith("m")) {
            multiplier = 1024L * 1024;
            text = text.substring(0, text.length() - 1);
        } else if (text.endsWith("g")) {
            multiplier = 1024L * 1024 * 1024;
            text = text.substring(0, text.length() - 1);
        }
        try {
            long size = Long.parseLong(text) * multiplier;
            return size > 0 ? size : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    static int bandOf(long used, long limit) {
        double ratio = (double) used / limit;
        if (ratio >= CRITICAL_RATIO) {
            return BAND_CRITICAL;
        }
        return ratio >= WARN_RATIO ? BAND_WARN : BAND_NORMAL;
    }

    static String ratioText(long used, long limit) {
        return limit <= 0 ? "n/a" : String.format(Locale.ROOT, "%.0f%%", used * 100d / limit);
    }

    static long mib(long bytes) {
        return bytes / (1024 * 1024);
    }
}
