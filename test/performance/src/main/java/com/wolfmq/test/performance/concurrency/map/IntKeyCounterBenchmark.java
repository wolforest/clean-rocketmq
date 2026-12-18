package com.wolfmq.test.performance.concurrency.map;

import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.CommandLineOptions;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.CommandLineOptionException;

/**
 * compare int-keyed counter update performance:
 *  - ConcurrentHashMap&lt;Integer, Long&gt;.merge(key, 1L, Long::sum)
 *  - HashMap&lt;Integer, AtomicLong&gt;.get(key).incrementAndGet()
 *  - AtomicLong[key].incrementAndGet()
 *
 * int keys make a plain array possible: the array path skips
 * hashing and key boxing entirely, the two map paths pay
 * Integer.valueOf on every lookup (only 0..127 is cached).
 *
 * maps/array are initialized once with a fixed key range,
 * no keys are added or removed while measuring.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgsAppend = {"-Xms1g", "-Xmx1g"})
@State(Scope.Benchmark)
public class IntKeyCounterBenchmark {

    @Param({"100", "500", "1000", "2000"})
    private int size;

    private ConcurrentHashMap<Integer, Long> concurrentMap;
    private HashMap<Integer, AtomicLong> atomicMap;
    private AtomicLong[] counterArray;

    @Setup(Level.Trial)
    public void setup() {
        concurrentMap = new ConcurrentHashMap<>();
        atomicMap = new HashMap<>();
        counterArray = new AtomicLong[size];

        for (int i = 0; i < size; i++) {
            concurrentMap.put(i, 0L);
            atomicMap.put(i, new AtomicLong());
            counterArray[i] = new AtomicLong();
        }
    }

    private int randomIndex() {
        return ThreadLocalRandom.current().nextInt(size);
    }

    @Benchmark
    public long concurrentMerge() {
        return concurrentMap.merge(randomIndex(), 1L, Long::sum);
    }

    /**
     * note: keys are fixed during measurement, so no resize happens
     * and concurrent reads of the HashMap buckets are de-facto safe.
     */
    @Benchmark
    public long atomicIncrement() {
        return atomicMap.get(randomIndex()).incrementAndGet();
    }

    @Benchmark
    public long arrayIncrement() {
        return counterArray[randomIndex()].incrementAndGet();
    }

    /**
     * args passthrough: mvn exec or java -cp ... IntKeyCounterBenchmark -wi 3 -i 3 -t 4
     * with no args: run all benchmarks at 1/2/4/8/16 threads
     */
    public static void main(String[] args) throws RunnerException {
        try {
            if (args.length > 0) {
                new Runner(new CommandLineOptions(args)).run();
                return;
            }
        } catch (CommandLineOptionException e) {
            throw new IllegalArgumentException("invalid jmh options: " + String.join(" ", args), e);
        }

        for (int threads : new int[] {1, 2, 4, 8, 16}) {
            Options options = new OptionsBuilder()
                .include(IntKeyCounterBenchmark.class.getSimpleName())
                .threads(threads)
                .shouldFailOnError(true)
                .build();

            new Runner(options).run();
        }
    }
}
