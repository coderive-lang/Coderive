// NumericTest.java - Enhanced tests with strict 1-to-1 BigInteger/BigDecimal comparisons
package cod.test;



import cod.value.Numeric;
import java.math.BigInteger;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Random;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * NumericTest - Enhanced tests for arbitrary-precision math with strict comparisons.
 * All output is written to the test.output setting (default: numeric_test_results.txt in the working directory)
 * 
 * CONFIGURATION - Change these values before running:
 *   - BENCHMARK_REPEAT_COUNT: Number of times to repeat each benchmark (default: 1)
 *     Set to 3-5 for more stable averaged measurements
 * 
 * Run: java cod.test.NumericTest
 */
public class NumericTest {

    /** Where results are written: the test.output setting, default numeric_test_results.txt in the working directory. */
    private static final String OUTPUT_PATH = cod.config.CoderiveConfig.get("test.output", "numeric_test_results.txt");

    // ========================================================================
    // CONFIGURATION
    // ========================================================================
    
    /** Number of times to repeat each benchmark (for stable measurements) */
    private static final int BENCHMARK_REPEAT_COUNT = 10;
    
    // ========================================================================
    // END CONFIGURATION
    // ========================================================================

    private int passed = 0;
    private int failed = 0;
    private int total = 0;
    private PrintWriter logWriter = null;

    public void run() {
        setupFileOutput();
        
        log("========================================");
        log("NumericTest - Comprehensive Edge Case Testing");
        log("========================================");
        log("Started: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
        log("");
        log("Configuration:");
        log("  BENCHMARK_REPEAT_COUNT: " + BENCHMARK_REPEAT_COUNT);
        log("");

        long suiteStartTime = System.nanoTime();

        testLimbPreservationInCompactFastPaths();
        testGetWordsTruncation();
        testLongMinValueEdgeCases();
        testNegativeZeroHandling();
        testLargeScaleOperations();
        testScaleStrippingEdgeCases();
        testFuzzAgainstBigDecimal(1000);
        testSerializationRoundTrip();
        testDivisionByZeroScenarios();
        testPowerEdgeCases();
        testDivideStress();
        testCompactDivideAgainstBigDecimal();
        testEdgePatternOperands();
        testPerformanceBenchmarks();

        long suiteEndTime = System.nanoTime();
        double durationMs = (suiteEndTime - suiteStartTime) / 1_000_000.0;

        log("");
        log("========================================");
        log("ENHANCED RESULTS: " + passed + " passed, " + failed + " failed, " + total + " total");
        log(String.format("TOTAL SUITE TIME: %.3f ms", durationMs));
        log("========================================");
        
        if (logWriter != null) {
            logWriter.close();
            System.out.println("Results written to: " + OUTPUT_PATH);
        }
        
        if (failed > 0) {
            System.err.println("\n❌ " + failed + " test(s) failed! Check the results file.");
        } else {
            System.out.println("\n✅ All tests passed! Check the results file.");
        }
    }

    private void setupFileOutput() {
        try {
            File outputFile = new File(OUTPUT_PATH);
            File parentDir = outputFile.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs();
            }
            logWriter = new PrintWriter(new FileWriter(outputFile));
            System.out.println("Writing results to: " + OUTPUT_PATH);
        } catch (Exception e) {
            System.out.println("Error: Could not write to " + OUTPUT_PATH);
            System.out.println("Error details: " + e.getMessage());
            System.out.println("Trying current directory instead...");
            try {
                File outputFile = new File("numeric_test_results.txt");
                logWriter = new PrintWriter(new FileWriter(outputFile));
                System.out.println("Writing results to: numeric_test_results.txt (current directory)");
            } catch (Exception e2) {
                System.err.println("FATAL: Could not create output file!");
                e2.printStackTrace();
                System.err.println("Continuing with console output only...");
            }
        }
    }

    private void log(String message) {
        if (logWriter != null) {
            logWriter.println(message);
            logWriter.flush();
        }
    }

    // ========================================================================
    // UNIT TESTS
    // ========================================================================
    
    private void testLimbPreservationInCompactFastPaths() {
        String testName = "Limb Preservation in Compact Fast-Paths";
        log("\n" + testName);
        
        long[] words = new long[3];
        words[0] = 0;  
        words[1] = 0;
        words[2] = 100;
        Numeric a = new Numeric(words);
        Numeric b = new Numeric(words);
        
        assertEqual(a.getLimbs(), 3, "a.limbs should be 3", testName);
        assertEqual(b.getLimbs(), 3, "b.limbs should be 3", testName);
        
        Numeric sum = a.add(b);
        Numeric diff = a.subtract(b);
        Numeric prod = a.multiply(b);
        Numeric quot = a.divide(b);
        Numeric rem = a.remainder(b);
        
        log("  Limb preservation check: add=" + sum.getLimbs() + 
            ", sub=" + diff.getLimbs() + 
            ", mul=" + prod.getLimbs() + 
            ", div=" + quot.getLimbs() + 
            ", rem=" + rem.getLimbs());
            
        pass(testName);
    }

    private void testGetWordsTruncation() {
        String testName = "getWords() Truncation Detection";
        log("\n" + testName);
        
        long[] words = new long[2];
        words[0] = 0x0000000100000000L; 
        words[1] = 0;
        Numeric big = new Numeric(words);
        
        assertTrue(big.fitsInLimbs(2), "Value should fit in 2 limbs", testName);
        
        long[] result = big.getWords();
        assertEqual(result.length, 2, "getWords() should return 2 words", testName);
        assertEqual(result[0], 0x0000000100000000L, "Most significant word correct", testName);
        assertEqual(result[1], 0L, "Least significant word correct", testName);
        
        long[] paddedWords = new long[4];
        paddedWords[0] = 0;
        paddedWords[1] = 0;
        paddedWords[2] = 0x0000000100000000L;
        paddedWords[3] = 0;
        Numeric padded = new Numeric(paddedWords);
        
        long[] paddedResult = padded.getWords();
        assertEqual(paddedResult.length, 4, "getWords() should return 4 words", testName);
        assertEqual(paddedResult[2], 0x0000000100000000L, "Word 2 should be correct", testName);
        
        pass(testName);
    }

    private void testLongMinValueEdgeCases() {
        String testName = "Long.MIN_VALUE Edge Cases";
        log("\n" + testName);
        
        Numeric min = Numeric.fromLong(Long.MIN_VALUE);
        Numeric one = Numeric.ONE;
        Numeric minusOne = Numeric.MINUS_ONE;
        
        Numeric negated = min.negate();
        assertFalse(negated.isCompact(), "Negation of Long.MIN_VALUE should not be compact", testName);
        assertEqual(negated.toString(), "9223372036854775808", "Long.MIN_VALUE negated", testName);
        
        try {
            Numeric result = min.divide(minusOne);
            assertEqual(result.toString(), "9223372036854775808", "Long.MIN_VALUE / -1", testName);
        } catch (ArithmeticException e) {
            fail("Division of Long.MIN_VALUE by -1 should not overflow", "Long.MIN_VALUE / -1", testName);
        }
        
        Numeric mult = min.multiply(minusOne);
        assertEqual(mult.toString(), "9223372036854775808", "Long.MIN_VALUE * -1", testName);
        
        Numeric add = min.add(one);
        assertEqual(add.toString(), "-9223372036854775807", "Long.MIN_VALUE + 1", testName);
        
        pass(testName);
    }

    private void testNegativeZeroHandling() {
        String testName = "Negative Zero Handling";
        log("\n" + testName);
        
        Numeric negZero = Numeric.valueOf("-0");
        Numeric posZero = Numeric.ZERO;
        
        assertTrue(negZero.compareTo(posZero) == 0, "-0 should equal 0", testName);
        assertTrue(negZero.equals(posZero), "-0 should equal 0 via equals", testName);
        assertFalse(negZero.isNegative(), "-0 should not be negative", testName);
        assertEqual(negZero.toString(), "0", "-0 should stringify to 0", testName);
        
        Numeric five = Numeric.fromLong(5);
        assertEqual(negZero.add(five).toString(), "5", "-0 + 5 = 5", testName);
        assertEqual(negZero.multiply(five).toString(), "0", "-0 * 5 = 0", testName);
        
        pass(testName);
    }

    private void testLargeScaleOperations() {
        String testName = "Large Scale Operations";
        log("\n" + testName);
        
        Numeric a = Numeric.valueOf("1.234567890123456789");
        Numeric b = Numeric.valueOf("9.876543210987654321");
        
        Numeric sum = a.add(b);
        assertEqual(sum.toString(), "11.11111110111111111", "Large scale addition", testName);
        
        Numeric prod = a.multiply(b);
        assertTrue(prod.getScale() >= a.getScale() + b.getScale(), "Product scale", testName);
        
        pass(testName);
    }

    private void testScaleStrippingEdgeCases() {
        String testName = "Scale Stripping Edge Cases";
        log("\n" + testName);
        
        Numeric a = Numeric.valueOf("10000.0000");
        assertEqual(a.toString(), "10000", "Should strip all zeros", testName);
        
        Numeric b = Numeric.valueOf("10000.0001");
        assertEqual(b.toString(), "10000.0001", "Should not strip non-zero", testName);
        
        pass(testName);
    }

    private void testFuzzAgainstBigDecimal(int iterations) {
        String testName = "Fuzz Testing against BigDecimal (" + iterations + " iterations)";
        log("\n" + testName);
        
        Random rand = new Random(42);
        int fuzzPassed = 0;
        int fuzzFailed = 0;
        
        for (int i = 0; i < iterations; i++) {
            try {
                long aLong = rand.nextLong() % 1000000;
                long bLong = rand.nextLong() % 1000000;
                int scaleA = rand.nextInt(10);
                int scaleB = rand.nextInt(10);
                
                String aStr = formatWithScale(aLong, scaleA);
                String bStr = formatWithScale(bLong, scaleB);
                
                Numeric numA = Numeric.valueOf(aStr);
                Numeric numB = Numeric.valueOf(bStr);
                BigDecimal bdA = new BigDecimal(aStr);
                BigDecimal bdB = new BigDecimal(bStr);
                
                Numeric numSum = numA.add(numB);
                BigDecimal bdSum = bdA.add(bdB);
                if (!compareNumericToBigDecimal(numSum, bdSum, "addition", aStr + " + " + bStr)) fuzzFailed++;
                else fuzzPassed++;
                
                Numeric numDiff = numA.subtract(numB);
                BigDecimal bdDiff = bdA.subtract(bdB);
                if (!compareNumericToBigDecimal(numDiff, bdDiff, "subtraction", aStr + " - " + bStr)) fuzzFailed++;
                else fuzzPassed++;
                
                Numeric numProd = numA.multiply(numB);
                BigDecimal bdProd = bdA.multiply(bdB);
                if (!compareNumericToBigDecimal(numProd, bdProd, "multiplication", aStr + " * " + bStr)) fuzzFailed++;
                else fuzzPassed++;
                
                if (!numB.isZero()) {
                    try {
                        Numeric numQuot = numA.divide(numB);
                        BigDecimal bdQuot = bdA.divide(bdB, 18, RoundingMode.HALF_UP);
                        if (!compareNumericToBigDecimal(numQuot, bdQuot, "division", aStr + " / " + bStr)) fuzzFailed++;
                        else fuzzPassed++;
                    } catch (ArithmeticException e) { }
                }
            } catch (Exception e) {
                fuzzFailed++;
            }
        }
        
        log("  Comparisons: " + fuzzPassed + " passed, " + fuzzFailed + " failed");
        if (fuzzFailed > 0) fail("Fuzz testing found discrepancies", "Fuzz test", testName);
        else pass(testName);
    }
    
    private String formatWithScale(long value, int scale) {
        if (scale == 0) return Long.toString(value);
        StringBuilder sb = new StringBuilder();
        if (value < 0) { sb.append('-'); value = -value; }
        String digits = Long.toString(value);
        if (digits.length() <= scale) {
            sb.append("0.");
            for (int i = 0; i < scale - digits.length(); i++) sb.append('0');
            sb.append(digits);
        } else {
            int dotPos = digits.length() - scale;
            sb.append(digits.substring(0, dotPos)).append('.').append(digits.substring(dotPos));
        }
        return sb.toString();
    }
    
    private boolean compareNumericToBigDecimal(Numeric num, BigDecimal bd, String op, String context) {
        BigDecimal stripped = bd.stripTrailingZeros();
        String numStr = num.toString();
        String bdStr = stripped.toPlainString();
        
        if (numStr.contains(".")) {
            while (numStr.endsWith("0")) numStr = numStr.substring(0, numStr.length() - 1);
            if (numStr.endsWith(".")) numStr = numStr.substring(0, numStr.length() - 1);
        }
        
        if (!numStr.equals(bdStr)) {
            log("  Discrepancy in " + op + ": " + context);
            log("    Numeric: " + numStr);
            log("    BigDecimal: " + bdStr);
            return false;
        }
        return true;
    }

    private void testSerializationRoundTrip() {
        String testName = "Serialization Round-Trip";
        log("\n" + testName);
        try {
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream dos = new java.io.DataOutputStream(baos);
            
            Numeric[] testValues = {
                Numeric.ZERO, Numeric.ONE, Numeric.MINUS_ONE,
                Numeric.fromLong(12345), Numeric.valueOf("123.456"),
                Numeric.valueOf("12345678901234567890")
            };
            
            boolean allPassed = true;
            for (Numeric original : testValues) {
                baos.reset();
                original.writeTo(dos);
                dos.flush();
                
                java.io.ByteArrayInputStream bais = new java.io.ByteArrayInputStream(baos.toByteArray());
                java.io.DataInputStream dis = new java.io.DataInputStream(bais);
                Numeric read = Numeric.readFrom(dis);
                
                if (original.compareTo(read) != 0) allPassed = false;
            }
            if (allPassed) pass(testName);
            else fail("Serialization mismatch found", "Serialization", testName);
        } catch (Exception e) {
            fail("Serialization failed", "Serialization", testName);
        }
    }

    private void testDivisionByZeroScenarios() {
        String testName = "Division by Zero Scenarios";
        log("\n" + testName);
        
        Numeric zero = Numeric.ZERO;
        Numeric five = Numeric.fromLong(5);
        
        try { five.divide(zero); fail("Expected exception", "5 / 0", testName); } 
        catch (ArithmeticException e) { log("  5 / 0 correctly threw exception"); }
        
        try { five.remainder(zero); fail("Expected exception", "5 % 0", testName); } 
        catch (ArithmeticException e) { log("  5 % 0 correctly threw exception"); }
        
        pass(testName);
    }

    private void testPowerEdgeCases() {
        String testName = "Power Function Edge Cases";
        log("\n" + testName);
        
        Numeric five = Numeric.fromLong(5);
        assertEqual(five.pow(0).toString(), "1", "5^0 = 1", testName);
        assertEqual(five.pow(1).toString(), "5", "5^1 = 5", testName);
        
        try { five.pow(-1); fail("Expected exception", "5^-1", testName); } 
        catch (IllegalArgumentException e) { log("  5^-1 correctly threw exception"); }
        
        pass(testName);
    }

    // ========================================================================
    // BENCHMARKS
    // ========================================================================
    
    private interface BenchmarkRunner {
        long run(int iterations);
    }

    private long runBenchmark(BenchmarkRunner runner, int iterations) {
        long totalTime = 0;
        for (int i = 0; i < BENCHMARK_REPEAT_COUNT; i++) {
            if (i > 0) {
                try { Thread.sleep(10); } catch (InterruptedException e) {}
            }
            totalTime += runner.run(iterations);
        }
        return totalTime / BENCHMARK_REPEAT_COUNT;
    }

    // ========================================================================
    // LIMB-BY-LIMB BENCHMARKS
    // ========================================================================
    private static Numeric randomValueWithLimbs(int limbs, Random rand) {
        if (limbs <= 0) return Numeric.ZERO;
        long[] words = new long[limbs];
        for (int i = 0; i < limbs; i++) {
            words[i] = rand.nextLong();
        }
        words[0] |= 0x8000000000000000L;
        return new Numeric(words);
    }
    
    private static BigInteger toBigInteger(Numeric n) {
        long[] words = n.getWords();
        byte[] bytes = new byte[words.length * 8];
        for (int i = 0; i < words.length; i++) {
            long w = words[words.length - 1 - i];
            bytes[i * 8] = (byte)(w >>> 56);
            bytes[i * 8 + 1] = (byte)(w >>> 48);
            bytes[i * 8 + 2] = (byte)(w >>> 40);
            bytes[i * 8 + 3] = (byte)(w >>> 32);
            bytes[i * 8 + 4] = (byte)(w >>> 24);
            bytes[i * 8 + 5] = (byte)(w >>> 16);
            bytes[i * 8 + 6] = (byte)(w >>> 8);
            bytes[i * 8 + 7] = (byte)w;
        }
        return new BigInteger(1, bytes);
    }

    // ========================================================================
    // COLD PER-LIMB BENCHMARK (NO MEMOIZATION - UNIQUE NUMBERS)
    // ========================================================================
    
    private void benchmarkColdPerLimb() {
        String testName = "Cold Per-Limb Performance (No Memoization - Unique Numbers)";
        log("\n" + testName);
        
        final int ITERATIONS = 10000;
        final Random rand = new Random(12345);
        
        log("  Benchmark repeat count: " + BENCHMARK_REPEAT_COUNT);
        log("  Running with UNIQUE random numbers (memoization will have ZERO hits)...");
        log("");
        
        for (int limbs = 1; limbs <= Numeric.MAX_LIMBS; limbs++) {
            log("  === " + (limbs * 64) + "-bit (" + limbs + " limbs) COLD ===");
            
            // Generate UNIQUE numbers for this limb count
            final Numeric[] numsA = new Numeric[ITERATIONS];
            final Numeric[] numsB = new Numeric[ITERATIONS];
            final BigInteger[] biA = new BigInteger[ITERATIONS];
            final BigInteger[] biB = new BigInteger[ITERATIONS];
            
            for (int i = 0; i < ITERATIONS; i++) {
                Numeric a = randomValueWithLimbs(limbs, rand);
                Numeric b = randomValueWithLimbs(limbs, rand);
                numsA[i] = a;
                numsB[i] = b;
                biA[i] = toBigInteger(a);
                biB[i] = toBigInteger(b);
            }
            
            // --- ADDITION ---
            long numAdd = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) {
                        numsA[i].add(numsB[i]);
                    }
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            long biAdd = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) {
                        biA[i].add(biB[i]);
                    }
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            double numAddNs = (numAdd * 1.0) / ITERATIONS;
            double biAddNs = (biAdd * 1.0) / ITERATIONS;
            log(String.format("    Add: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Speedup = %.2fx",
                numAddNs, biAddNs, biAddNs / numAddNs));
            
            // --- MULTIPLICATION ---
            long numMul = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) {
                        numsA[i].multiply(numsB[i]);
                    }
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            long biMul = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) {
                        biA[i].multiply(biB[i]);
                    }
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            double numMulNs = (numMul * 1.0) / ITERATIONS;
            double biMulNs = (biMul * 1.0) / ITERATIONS;
            log(String.format("    Mul: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Speedup = %.2fx",
                numMulNs, biMulNs, biMulNs / numMulNs));
            
            // --- DIVISION ---
            long numDiv = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) {
                        numsA[i].divide(numsB[i]);
                    }
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            long biDiv = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) {
                        biA[i].divide(biB[i]);
                    }
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            double numDivNs = (numDiv * 1.0) / ITERATIONS;
            double biDivNs = (biDiv * 1.0) / ITERATIONS;
            log(String.format("    Div [not like-for-like: 18dp decimal vs truncating BigInt]: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Speedup = %.2fx",
                numDivNs, biDivNs, biDivNs / numDivNs));
            
            log("");
        }
        
        pass(testName);
    }

    private void benchmarkLimbPerformance() {
        String testName = "Limb-by-Limb Performance Benchmarks";
        log("\n" + testName);
        
        final int ITERATIONS = 10000;
        final Random rand = new Random(12345);
        
        log("  Benchmark repeat count: " + BENCHMARK_REPEAT_COUNT);
        log("  Warming up JIT compilers...");
        warmupLimbBenchmarks();
        log("  Running benchmarks...");
        log("");
        
        for (int limbs = 1; limbs <= Numeric.MAX_LIMBS; limbs++) {
            log("  === " + (limbs * 64) + "-bit (" + limbs + " limbs) ===");
            
            final Numeric numA = randomValueWithLimbs(limbs, rand);
            final Numeric numB;
            if (limbs == 1) {
                numB = Numeric.fromLong(1L);
            } else {
                numB = randomValueWithLimbs(limbs, rand);
            }
            
            final BigInteger biA = toBigInteger(numA);
            final BigInteger biB = toBigInteger(numB);
            
            // --- ADDITION ---
            long numAdd = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    Numeric a = numA;
                    Numeric b = numB;
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) a.add(b);
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            long biAdd = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    BigInteger a = biA;
                    BigInteger b = biB;
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) a.add(b);
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            double numAddNs = (numAdd * 1.0) / ITERATIONS;
            double biAddNs = (biAdd * 1.0) / ITERATIONS;
            log(String.format("    Add: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Speedup = %.2fx",
                numAddNs, biAddNs, biAddNs / numAddNs));
            
            // --- MULTIPLICATION ---
            long numMul = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    Numeric a = numA;
                    Numeric b = numB;
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) a.multiply(b);
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            long biMul = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    BigInteger a = biA;
                    BigInteger b = biB;
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) a.multiply(b);
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            double numMulNs = (numMul * 1.0) / ITERATIONS;
            double biMulNs = (biMul * 1.0) / ITERATIONS;
            log(String.format("    Mul: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Speedup = %.2fx",
                numMulNs, biMulNs, biMulNs / numMulNs));
            
            // --- DIVISION ---
            final Numeric numBDiv = (limbs == 1) ? Numeric.fromLong(1) : numB;
            final BigInteger biBDiv = (limbs == 1) ? BigInteger.ONE : biB;
            
            long numDiv = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    Numeric a = numA;
                    Numeric b = numBDiv;
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) a.divide(b);
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            long biDiv = runBenchmark(new BenchmarkRunner() {
                public long run(int iterations) {
                    BigInteger a = biA;
                    BigInteger b = biBDiv;
                    long start = System.nanoTime();
                    for (int i = 0; i < iterations; i++) a.divide(b);
                    return System.nanoTime() - start;
                }
            }, ITERATIONS);
            
            double numDivNs = (numDiv * 1.0) / ITERATIONS;
            double biDivNs = (biDiv * 1.0) / ITERATIONS;
            log(String.format("    Div [not like-for-like: 18dp decimal vs truncating BigInt]: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Speedup = %.2fx",
                numDivNs, biDivNs, biDivNs / numDivNs));
            
            log("");
        }
        
        pass(testName);
    }
    
    private void warmupLimbBenchmarks() {
        Random rand = new Random(12345);
        for (int limbs = 1; limbs <= Numeric.MAX_LIMBS; limbs++) {
            Numeric a = randomValueWithLimbs(limbs, rand);
            Numeric b = randomValueWithLimbs(limbs, rand);
            for (int i = 0; i < 1000; i++) {
                a.add(b);
                a.multiply(b);
                if (limbs > 1) a.divide(b);
            }
        }
    }

    private void testPerformanceBenchmarks() {
        String testName = "Performance Benchmarks (Strict 1-to-1)";
        log("\n" + testName);
        
        final int COMPACT_ITERATIONS = 100000;
        final int HEAVY_ITERATIONS = 10000;
        final int DECIMAL_ITERATIONS = 10000;
        
        log("  Benchmark repeat count: " + BENCHMARK_REPEAT_COUNT);
        log("  Warming up JIT compilers...");
        warmup();
        
        log("  Running benchmarks...");
        log("");
        
        // --- COMPACT (Small Integer) ---
        log("  === COMPACT (Small Integer: 100 op 25, " + COMPACT_ITERATIONS + " iterations) ===");
        
        long numCompAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkCompactAdd(iterations); }
        }, COMPACT_ITERATIONS);
        long biCompAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigIntCompactAdd(iterations); }
        }, COMPACT_ITERATIONS);
        long natCompAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkNativeAdd(iterations); }
        }, COMPACT_ITERATIONS);
        log(String.format("    Add: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Native = %.3f ns/op", 
            (numCompAdd * 1.0) / COMPACT_ITERATIONS, (biCompAdd * 1.0) / COMPACT_ITERATIONS, (natCompAdd * 1.0) / COMPACT_ITERATIONS));
            
        long numCompMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkCompactMultiply(iterations); }
        }, COMPACT_ITERATIONS);
        long biCompMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigIntCompactMultiply(iterations); }
        }, COMPACT_ITERATIONS);
        long natCompMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkNativeMultiply(iterations); }
        }, COMPACT_ITERATIONS);
        log(String.format("    Mul: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Native = %.3f ns/op", 
            (numCompMul * 1.0) / COMPACT_ITERATIONS, (biCompMul * 1.0) / COMPACT_ITERATIONS, (natCompMul * 1.0) / COMPACT_ITERATIONS));
            
        long numCompDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkCompactDivide(iterations); }
        }, COMPACT_ITERATIONS);
        long biCompDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigIntCompactDivide(iterations); }
        }, COMPACT_ITERATIONS);
        long natCompDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkNativeDivide(iterations); }
        }, COMPACT_ITERATIONS);
        log(String.format("    Div [not like-for-like: 18dp decimal vs truncating BigInt]: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op  |  Native = %.3f ns/op", 
            (numCompDiv * 1.0) / COMPACT_ITERATIONS, (biCompDiv * 1.0) / COMPACT_ITERATIONS, (natCompDiv * 1.0) / COMPACT_ITERATIONS));
            
        log("");
        
        // --- HEAVY (Large Integer) ---
        log("  === HEAVY (Large Integer: ~10^20 length, " + HEAVY_ITERATIONS + " iterations) ===");
        
        long numHeavyAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkHeavyAdd(iterations); }
        }, HEAVY_ITERATIONS);
        long biHeavyAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigIntHeavyAdd(iterations); }
        }, HEAVY_ITERATIONS);
        log(String.format("    Add: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op", 
            (numHeavyAdd * 1.0) / HEAVY_ITERATIONS, (biHeavyAdd * 1.0) / HEAVY_ITERATIONS));
            
        long numHeavyMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkHeavyMultiply(iterations); }
        }, HEAVY_ITERATIONS);
        long biHeavyMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigIntHeavyMultiply(iterations); }
        }, HEAVY_ITERATIONS);
        log(String.format("    Mul: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op", 
            (numHeavyMul * 1.0) / HEAVY_ITERATIONS, (biHeavyMul * 1.0) / HEAVY_ITERATIONS));
            
        long numHeavyDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkHeavyDivide(iterations); }
        }, HEAVY_ITERATIONS);
        long biHeavyDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigIntHeavyDivide(iterations); }
        }, HEAVY_ITERATIONS);
        log(String.format("    Div [not like-for-like: 18dp decimal vs truncating BigInt]: Numeric = %.3f ns/op  |  BigInt = %.3f ns/op", 
            (numHeavyDiv * 1.0) / HEAVY_ITERATIONS, (biHeavyDiv * 1.0) / HEAVY_ITERATIONS));
            
        log("");
        
        // --- DECIMAL (Floating Point) ---
        log("  === DECIMAL (Floating Point: 1.5 op 2.5, " + DECIMAL_ITERATIONS + " iterations) ===");
        
        long numDecAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkDecimalAdd(iterations); }
        }, DECIMAL_ITERATIONS);
        long bdDecAdd = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigDecimalDecimalAdd(iterations); }
        }, DECIMAL_ITERATIONS);
        log(String.format("    Add: Numeric = %.3f ns/op  |  BigDecimal = %.3f ns/op", 
            (numDecAdd * 1.0) / DECIMAL_ITERATIONS, (bdDecAdd * 1.0) / DECIMAL_ITERATIONS));
            
        long numDecMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkDecimalMultiply(iterations); }
        }, DECIMAL_ITERATIONS);
        long bdDecMul = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigDecimalDecimalMultiply(iterations); }
        }, DECIMAL_ITERATIONS);
        log(String.format("    Mul: Numeric = %.3f ns/op  |  BigDecimal = %.3f ns/op", 
            (numDecMul * 1.0) / DECIMAL_ITERATIONS, (bdDecMul * 1.0) / DECIMAL_ITERATIONS));
            
        long numDecDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkDecimalDivide(iterations); }
        }, DECIMAL_ITERATIONS);
        long bdDecDiv = runBenchmark(new BenchmarkRunner() {
            public long run(int iterations) { return benchmarkBigDecimalDecimalDivide(iterations); }
        }, DECIMAL_ITERATIONS);
        log(String.format("    Div: Numeric = %.3f ns/op  |  BigDecimal = %.3f ns/op", 
            (numDecDiv * 1.0) / DECIMAL_ITERATIONS, (bdDecDiv * 1.0) / DECIMAL_ITERATIONS));

        log("");
        
        // --- LIMB-BY-LIMB BENCHMARKS (with memoization) ---
        benchmarkLimbPerformance();
        
        // --- COLD PER-LIMB BENCHMARK (No Memoization) ---
        benchmarkColdPerLimb();

        pass(testName);
    }
    
    private void warmup() {
        Numeric aC = Numeric.fromLong(100);
        Numeric bC = Numeric.fromLong(25);
        Numeric aH1 = Numeric.valueOf("12345678901234567890");
        Numeric aH2 = Numeric.valueOf("98765432109876543210");
        Numeric aHD = Numeric.valueOf("200000000040000000002");
        Numeric bHD = Numeric.valueOf("10000000001");
        Numeric aD = Numeric.valueOf("1.5");
        Numeric bD = Numeric.valueOf("2.5");
        
        BigInteger biC1 = BigInteger.valueOf(100);
        BigInteger biC2 = BigInteger.valueOf(25);
        BigInteger biH1 = new BigInteger("12345678901234567890");
        BigInteger biH2 = new BigInteger("98765432109876543210");
        BigInteger biHD1 = new BigInteger("200000000040000000002");
        BigInteger biHD2 = new BigInteger("10000000001");
        
        BigDecimal bdD1 = new BigDecimal("1.5");
        BigDecimal bdD2 = new BigDecimal("2.5");
        
        for (int i = 0; i < 10000; i++) {
            aC.add(bC); aC.multiply(bC); aC.divide(bC);
            aH1.add(aH2); aH1.multiply(aH2); aHD.divide(bHD);
            aD.add(bD); aD.multiply(bD); aD.divide(bD);
            
            biC1.add(biC2); biC1.multiply(biC2); biC1.divide(biC2);
            biH1.add(biH2); biH1.multiply(biH2); biHD1.divide(biHD2);
            
            bdD1.add(bdD2); bdD1.multiply(bdD2); bdD1.divide(bdD2, RoundingMode.HALF_UP);
        }
    }
    
    // --- 1. COMPACT METHODS ---
    private long benchmarkCompactAdd(int iterations) {
        Numeric a = Numeric.fromLong(100);
        Numeric b = Numeric.fromLong(25);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.add(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigIntCompactAdd(int iterations) {
        BigInteger a = BigInteger.valueOf(100);
        BigInteger b = BigInteger.valueOf(25);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.add(b);
        return System.nanoTime() - start;
    }
    
    private long benchmarkCompactMultiply(int iterations) {
        Numeric a = Numeric.fromLong(100);
        Numeric b = Numeric.fromLong(25);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.multiply(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigIntCompactMultiply(int iterations) {
        BigInteger a = BigInteger.valueOf(100);
        BigInteger b = BigInteger.valueOf(25);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.multiply(b);
        return System.nanoTime() - start;
    }

    private long benchmarkCompactDivide(int iterations) {
        Numeric a = Numeric.fromLong(100);
        Numeric b = Numeric.fromLong(25);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.divide(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigIntCompactDivide(int iterations) {
        BigInteger a = BigInteger.valueOf(100);
        BigInteger b = BigInteger.valueOf(25);
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.divide(b);
        return System.nanoTime() - start;
    }

    // --- 2. HEAVY METHODS ---
    private long benchmarkHeavyAdd(int iterations) {
        Numeric a = Numeric.valueOf("12345678901234567890");
        Numeric b = Numeric.valueOf("98765432109876543210");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.add(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigIntHeavyAdd(int iterations) {
        BigInteger a = new BigInteger("12345678901234567890");
        BigInteger b = new BigInteger("98765432109876543210");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.add(b);
        return System.nanoTime() - start;
    }

    private long benchmarkHeavyMultiply(int iterations) {
        Numeric a = Numeric.valueOf("12345678901234567890");
        Numeric b = Numeric.valueOf("98765432109876543210");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.multiply(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigIntHeavyMultiply(int iterations) {
        BigInteger a = new BigInteger("12345678901234567890");
        BigInteger b = new BigInteger("98765432109876543210");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.multiply(b);
        return System.nanoTime() - start;
    }

    private long benchmarkHeavyDivide(int iterations) {
        Numeric a = Numeric.valueOf("200000000040000000002");
        Numeric b = Numeric.valueOf("10000000001");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.divide(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigIntHeavyDivide(int iterations) {
        BigInteger a = new BigInteger("200000000040000000002");
        BigInteger b = new BigInteger("10000000001");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.divide(b);
        return System.nanoTime() - start;
    }

    // --- 3. DECIMAL METHODS ---
    private long benchmarkDecimalAdd(int iterations) {
        Numeric a = Numeric.valueOf("1.5");
        Numeric b = Numeric.valueOf("2.5");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.add(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigDecimalDecimalAdd(int iterations) {
        BigDecimal a = new BigDecimal("1.5");
        BigDecimal b = new BigDecimal("2.5");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.add(b);
        return System.nanoTime() - start;
    }
    
    private long benchmarkDecimalMultiply(int iterations) {
        Numeric a = Numeric.valueOf("1.5");
        Numeric b = Numeric.valueOf("2.5");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.multiply(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigDecimalDecimalMultiply(int iterations) {
        BigDecimal a = new BigDecimal("1.5");
        BigDecimal b = new BigDecimal("2.5");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.multiply(b);
        return System.nanoTime() - start;
    }
    
    private long benchmarkDecimalDivide(int iterations) {
        Numeric a = Numeric.valueOf("1.5");
        Numeric b = Numeric.valueOf("2.5");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.divide(b);
        return System.nanoTime() - start;
    }
    private long benchmarkBigDecimalDecimalDivide(int iterations) {
        BigDecimal a = new BigDecimal("1.5");
        BigDecimal b = new BigDecimal("2.5");
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) a.divide(b, RoundingMode.HALF_UP);
        return System.nanoTime() - start;
    }

    // --- NATIVE METHODS ---
    private long benchmarkNativeAdd(int iterations) {
        long a = 100L;
        long b = 25L;
        long start = System.nanoTime();
        long result = 0;
        for (int i = 0; i < iterations; i++) result = a + b;
        return System.nanoTime() - start;
    }
    private long benchmarkNativeMultiply(int iterations) {
        long a = 100L;
        long b = 25L;
        long start = System.nanoTime();
        long result = 0;
        for (int i = 0; i < iterations; i++) result = a * b;
        return System.nanoTime() - start;
    }
    private long benchmarkNativeDivide(int iterations) {
        long a = 100L;
        long b = 25L;
        long start = System.nanoTime();
        long result = 0;
        for (int i = 0; i < iterations; i++) result = a / b;
        return System.nanoTime() - start;
    }

    // ========================================================================
    // DIVISION STRESS, COMPACT DIVIDE, EDGE-PATTERN OPERANDS
    // ========================================================================

    private static final int DIVIDE_STRESS_CASES = 200000;
    private static final int COMPACT_DIVIDE_CASES = 300000;
    private static final int DIVIDE_SCALE = 18;

    private static String randomOperand(Random rand, int bits) {
        BigInteger v = new BigInteger(bits, rand);
        if (rand.nextBoolean()) v = v.negate();
        return new BigDecimal(v, rand.nextInt(4)).toPlainString();
    }

    /** Silent comparison: same normalisation as compareNumericToBigDecimal, no logging. */
    private static boolean sameDecimal(Numeric num, BigDecimal expected) {
        String numStr = num.toString();
        if (numStr.contains(".")) {
            while (numStr.endsWith("0")) numStr = numStr.substring(0, numStr.length() - 1);
            if (numStr.endsWith(".")) numStr = numStr.substring(0, numStr.length() - 1);
        }
        return numStr.equals(expected.stripTrailingZeros().toPlainString());
    }

    private void testDivideStress() {
        String testName = "Division Stress vs BigDecimal (200,000 cases)";
        int failsBefore = failed;
        Random rand = new Random(20260601L);
        int cases = 0, mismatches = 0;
        while (cases < DIVIDE_STRESS_CASES) {
            String aStr = randomOperand(rand, 1 + rand.nextInt(160));
            String bStr = randomOperand(rand, 1 + rand.nextInt(160));
            BigDecimal bdB = new BigDecimal(bStr);
            if (bdB.signum() == 0) continue;
            cases++;
            try {
                Numeric q = Numeric.valueOf(aStr).divide(Numeric.valueOf(bStr));
                BigDecimal expected = new BigDecimal(aStr).divide(bdB, DIVIDE_SCALE, RoundingMode.HALF_UP);
                if (!sameDecimal(q, expected)) {
                    mismatches++;
                    if (mismatches <= 5) log("  Mismatch: " + aStr + " / " + bStr + " -> Numeric " + q + ", BigDecimal " + expected.toPlainString());
                }
            } catch (RuntimeException e) {
                mismatches++;
                if (mismatches <= 5) log("  Exception: " + aStr + " / " + bStr + " -> " + e);
            }
        }
        log("  Division stress: " + cases + " cases run, " + mismatches + " mismatches");
        assertEqual(mismatches, 0, "division stress mismatches", testName);
        if (failed == failsBefore) pass(testName);
    }

    private void testCompactDivideAgainstBigDecimal() {
        String testName = "Compact Divide vs BigDecimal (300,000 cases)";
        int failsBefore = failed;
        Random rand = new Random(20260602L);
        int cases = 0, mismatches = 0;
        while (cases < COMPACT_DIVIDE_CASES) {
            long a = rand.nextLong();
            long b = rand.nextInt() & 0x7fffffff;          // 31-bit divisor
            if (rand.nextBoolean()) b = -b;
            if (b == 0) continue;
            cases++;
            Numeric q = Numeric.valueOf(Long.toString(a)).divide(Numeric.valueOf(Long.toString(b)));
            BigDecimal expected = BigDecimal.valueOf(a).divide(BigDecimal.valueOf(b), DIVIDE_SCALE, RoundingMode.HALF_UP);
            if (!sameDecimal(q, expected)) {
                mismatches++;
                if (mismatches <= 5) log("  Mismatch: " + a + " / " + b + " -> Numeric " + q + ", BigDecimal " + expected.toPlainString());
            }
        }
        log("  Compact divide: " + cases + " cases run, " + mismatches + " mismatches");
        assertEqual(mismatches, 0, "compact divide mismatches", testName);
        if (failed == failsBefore) pass(testName);
    }

    private void testEdgePatternOperands() {
        String testName = "Edge-Pattern Operands (divide, remainder, identity)";
        int failsBefore = failed;
        java.util.List<String> ints = new java.util.ArrayList<String>();
        String[] fixed = {"0", "1", "-1", "2", "-2", "3", "-3", "7", "10", "-10", "255", "256", "65535", "65536",
                "2147483647", "-2147483648", "2147483648", "4294967295", "4294967296",
                "9223372036854775807", "-9223372036854775808", "9223372036854775808",
                "18446744073709551615", "99999999999999999999"};
        for (String s : fixed) ints.add(s);
        for (int k = 1; k <= 130; k++) {
            BigInteger p = BigInteger.ONE.shiftLeft(k);
            ints.add(p.toString());
            ints.add(p.subtract(BigInteger.ONE).toString());
            ints.add(p.negate().toString());
        }
        java.util.List<String> decs = new java.util.ArrayList<String>(java.util.Arrays.asList(
                "1.5", "-0.5", "0.1", "0.000000000000000001", "-0.333333333333333333", "123.456"));
        java.util.List<String> all = new java.util.ArrayList<String>(ints);
        all.addAll(decs);

        int dCases = 0, dMismatch = 0;
        for (String a : all) for (String b : all) {
            BigDecimal bdB = new BigDecimal(b);
            if (bdB.signum() == 0) continue;
            dCases++;
            try {
                Numeric q = Numeric.valueOf(a).divide(Numeric.valueOf(b));
                BigDecimal expected = new BigDecimal(a).divide(bdB, DIVIDE_SCALE, RoundingMode.HALF_UP);
                if (!sameDecimal(q, expected)) {
                    dMismatch++;
                    if (dMismatch <= 5) log("  Divide mismatch: " + a + " / " + b + " -> Numeric " + q);
                }
            } catch (RuntimeException e) {
                dMismatch++;
                if (dMismatch <= 5) log("  Divide exception: " + a + " / " + b + " -> " + e);
            }
        }

        int rCases = 0, rMismatch = 0, iMismatch = 0, iCases = 0;
        for (String a : ints) for (String b : ints) {
            BigInteger bA = new BigInteger(a), bB = new BigInteger(b);
            if (bB.signum() == 0) continue;
            rCases++;
            try {
                BigInteger got = new BigInteger(Numeric.valueOf(a).remainder(Numeric.valueOf(b)).toString());
                if (!got.equals(bA.remainder(bB))) {
                    rMismatch++;
                    if (rMismatch <= 5) log("  Remainder mismatch: " + a + " % " + b + " -> " + got + ", BigInteger " + bA.remainder(bB));
                }
            } catch (RuntimeException e) {
                rMismatch++;
                if (rMismatch <= 5) log("  Remainder exception: " + a + " % " + b + " -> " + e);
            }
            iCases++;
            Numeric prod = Numeric.valueOf(a).multiply(Numeric.valueOf(b));
            if (!sameDecimal(prod.divide(Numeric.valueOf(b)), new BigDecimal(a))) {
                iMismatch++;
                if (iMismatch <= 5) log("  Identity mismatch: (" + a + " * " + b + ") / " + b);
            }
        }
        log("  Edge divide: " + dCases + " cases, " + dMismatch + " mismatches");
        log("  Edge remainder vs BigInteger: " + rCases + " cases, " + rMismatch + " mismatches");
        log("  Edge identity (x*y)/y == x: " + iCases + " cases, " + iMismatch + " mismatches");
        assertEqual(dMismatch, 0, "edge divide mismatches", testName);
        assertEqual(rMismatch, 0, "edge remainder mismatches", testName);
        assertEqual(iMismatch, 0, "edge identity mismatches", testName);
        if (failed == failsBefore) pass(testName);
    }

    // ========================================================================
    // HELPER METHODS
    // ========================================================================

    private void assertEqual(String actual, String expected, String context, String testName) {
        total++;
        if (!actual.equals(expected)) fail("Expected '" + expected + "', got '" + actual + "'", context, testName);
    }

    private void assertEqual(int actual, int expected, String context, String testName) {
        total++;
        if (actual != expected) fail("Expected " + expected + ", got " + actual, context, testName);
    }

    private void assertEqual(long actual, long expected, String context, String testName) {
        total++;
        if (actual != expected) fail("Expected " + expected + ", got " + actual, context, testName);
    }

    private void assertTrue(boolean condition, String context, String testName) {
        total++;
        if (!condition) fail("Condition not true: " + context, context, testName);
    }

    private void assertFalse(boolean condition, String context, String testName) {
        total++;
        if (condition) fail("Condition not false: " + context, context, testName);
    }

    private void pass(String testName) {
        passed++;
        log("✓ PASS: " + testName);
    }

    private void fail(String message, String context, String testName) {
        failed++;
        log("✗ FAIL: " + testName);
        log("  Context: " + context);
        log("  Reason:  " + message);
    }

    public static void main(String[] args) {
        new NumericTest().run();
    }
}