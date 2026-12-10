package org.binclass.cli;

import java.io.IOException;
import java.util.Map;

import org.binclass.algorithms.bootstrap.BootstrapConfig;
import org.binclass.algorithms.bootstrap.BootstrapEngine;
import org.binclass.algorithms.bootstrap.BootstrapResult;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.gla.GLAConfig;
import org.binclass.algorithms.io.PartitionWriter;
import org.binclass.algorithms.util.MathUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bootstrap GLA trials command. Delegates the per-trial loop, the statistical
 * analysis and the correlation helpers to the shared {@link BootstrapEngine}
 * (PRD §10.0 decision 1); this command keeps only the CLI concerns: option
 * parsing, filebase loading and the {@code -P} file write.
 */
public class BootstrapCommand implements BaseCommand {

    private static final Logger log = LoggerFactory
            .getLogger(BootstrapCommand.class);

    @Override
    public String getName() {
        return "bootstrap";
    }

    @Override
    public String getDescription() {
        return "Run bootstrap GLA trials for statistical analysis";
    }

    @Override
    public int execute(CliParser.CommandArgs args) throws Exception {
        Map<String, String> opts = args.options();

        int vecsToGen = parseOptionInt(opts, "-v",
                "Invalid vecs_to_gen: " + opts.get("-v"));

        boolean saveBestBoots = opts.containsKey("-P");
        boolean jeffreysPrior = opts.containsKey("-J");

        int heuristic = parseOptionInt(opts, "-r",
                "Invalid heuristic type: " + opts.get("-r"));

        int bootstrapSize = parseOptionInt(opts, "-N",
                "Invalid bootstrap_size: " + opts.get("-N"), 50);

        // -K directly specifies the number of clusters. The C parser stored
        // k = K + 1 because C reserves array slot 0 for the (optional)
        // trashcan; every Java Partition cluster is a real one, so no offset
        // applies here.
        int bootstrapK = parseOptionInt(opts, "-K",
                "Invalid bootstrap_k: " + opts.get("-K"));

        double epsilon = parseEpsilon(opts);
        int bootstrapI = parseBootstrapI(opts);

        setupVerboseMode(opts);
        boolean classWeights = opts.containsKey("-w");

        int centroidType = parseCentroidType(opts);

        String filebase = opts.getOrDefault("filebase", args.command());

        log.info("Bootstrap command executed with:");
        log.info("  Filebase: {}", filebase);
        log.info("  Bootstrap k: {}", bootstrapK);
        log.info("  Number of trials (-N): {}", bootstrapSize);
        log.info("  Resamplings (-I): {}", bootstrapI);
        log.info("  Save best boots: {}", saveBestBoots);

        // Load vectors from data files
        VectorSet vectorSet = DataLoader.loadVectors(filebase);

        // Size the log2-factorial lookup table used by stochastic complexity.
        // Mirrors C bootstraper(): the bootstrap trials may reference factorial
        // indices up to vecs_to_gen, so the table must cover max(size(V),
        // vecs_to_gen) + k rather than only the dataset size.
        int tot = vectorSet.size();
        if (vecsToGen > tot) {
            tot = vecsToGen;
        }
        MathUtils.prepareLog2Factorials(tot + bootstrapK);

        // Build GLAConfig from parsed CLI options
        GLAConfig config = new GLAConfig(
                epsilon, // convergence threshold
                1.8, // pnnThreshold (default)
                heuristic, // heuristic type
                1, // alternateMode (default)
                centroidType, // centroid type
                0, // maxIter (use default)
                1000, // safetyLimit
                0, // iterBase
                vectorSet.size(), // n: total vectors
                20, // kstopwhen (-S flag)
                5, // kcStopWhen (-W flag)
                classWeights, // use class weights or uniform
                false, // rounded (fractional centroids by default)
                jeffreysPrior, // use Jeffreys prior for stochastic complexity
                false, // trashcan (disabled by default)
                false, // analyseMissing (disabled by default)
                false, // logCentroids (disabled by default)
                0.0, // firstD (no initial distance)
                false, // bestCodeLength (false by default)
                1, // distanceType (HAM by default)
                1, // heuristicCount (default)
                false, // filterExactK (disabled by default)
                false, // requireBetter (disabled by default)
                false, // lsCycler (disabled by default)
                false, // lsAdaptive (disabled by default)
                false, // decreasingEpsilon
                true, // alternateWorstMatch (default per C vars.c)
                false // alternateEmptyCellFix
        );

        // Number of bootstrap trials mirrors C bootstraper(): the number of
        // partitions generated is driven by -N (bootstrap_size), while -I
        // (bootstrap_i) controls resampling iterations for the MLE/correlation
        // analysis performed after all trials complete.
        int numTrials = Math.max(1, bootstrapSize);

        log.info("Running {} bootstrap GLA trials with k={}, size={}",
                numTrials, bootstrapK, bootstrapSize);

        // Delegate the per-trial loop and the statistical analysis to the
        // shared engine (PRD §10.1); the engine also posts the progress and
        // result events the Bootstrap display listens for.
        BootstrapResult results = BootstrapEngine.run(vectorSet,
                new BootstrapConfig(bootstrapK, numTrials, bootstrapI,
                        config));

        // Save the best partition to <filebase>.par when -P is set. Mirrors C
        // bootstraper(): inf_write_partition(p,P) after the trials complete and
        // the best-scoring partition has been selected.
        if (saveBestBoots && results.bestPartition() != null) {
            String parFile = filebase + ".par";
            try {
                PartitionWriter.writePartition(results.bestPartition(),
                        parFile);
                log.info("Saved best bootstrap partition with SC={} to {}",
                        results.minSC(), parFile);
            } catch (IOException ex) {
                throw new IOException(
                        "Failed to save best bootstrap partition: "
                                + ex.getMessage(),
                        ex);
            }
        }

        log.info("Bootstrap analysis complete");

        return 0;
    }

    /**
     * Parses the optional {@code -E} epsilon option, defaulting to 0.001.
     *
     * @param opts
     *            the parsed CLI options
     * @return the convergence threshold (must be &lt; 0.5)
     */
    private static double parseEpsilon(Map<String, String> opts) {
        if (!opts.containsKey("-E")) {
            return 0.001;
        }
        try {
            double epsilon = Double.parseDouble(opts.get("-E"));
            if (epsilon >= 0.5) {
                throw new IllegalArgumentException("Epsilon must be < 0.5");
            }
            return epsilon;
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(
                    "Invalid epsilon value: " + opts.get("-E"));
        }
    }

    /**
     * Parses the optional {@code -I} bootstrap_i option, defaulting to 0.
     *
     * @param opts
     *            the parsed CLI options
     * @return the number of resampling iterations (0 disables resampling)
     */
    private static int parseBootstrapI(Map<String, String> opts) {
        if (!opts.containsKey("-I")) {
            return 0;
        }
        try {
            return Integer.parseInt(opts.get("-I"));
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(
                    "Invalid bootstrap_i: " + opts.get("-I"));
        }
    }

    /**
     * Parses the optional {@code -c} centroid type, defaulting to 1 (RAND).
     * Valid values are 1, 2, 3, and 5.
     *
     * @param opts
     *            the parsed CLI options
     * @return the selected centroid type
     */
    private static int parseCentroidType(Map<String, String> opts) {
        if (!opts.containsKey("-c")) {
            return 1;
        }
        try {
            int centroidType = Integer.parseInt(opts.get("-c"));
            if (centroidType != 1 && centroidType != 2 && centroidType != 3
                    && centroidType != 5) {
                throw new IllegalArgumentException(
                        "Centroid type must be 1,2,3, or 5");
            }
            return centroidType;
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(
                    "Invalid centroid_type: " + opts.get("-c"));
        }
    }
}
