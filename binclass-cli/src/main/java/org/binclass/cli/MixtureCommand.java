package org.binclass.cli;

import java.util.Map;

import org.binclass.algorithms.classify.MixtureClassifier;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.io.CentroidWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mixture classifier (EM algorithm) command.
 */
public class MixtureCommand implements BaseCommand {

    private static final Logger log = LoggerFactory
            .getLogger(MixtureCommand.class);

    @Override
    public String getName() {
        return "mixture";
    }

    @Override
    public String getDescription() {
        return "Apply mixture classifier using EM algorithm";
    }

    @Override
    public int execute(CliParser.CommandArgs args) throws Exception {
        Map<String, String> opts = args.options();

        setupVerboseMode(opts);

        double epsilon = parseOptionDouble(opts, "-E",
                "Invalid epsilon value: " + opts.get("-E"), 0.001);

        // C semantics (parser.c parse_mixture): -k states the number of
        // mixture classes; the EM loop then uses exactly that many components
        // (C stores mixture_classes = k + 1 and iterates over
        // mixture_classes - 1 slots). Default to 2 when -k is absent.
        int numComponents = parseOptionInt(opts, "-k",
                "Invalid mixture_classes: " + opts.get("-k"));
        if (numComponents < 1) {
            numComponents = 2;
        }

        // C semantics: -s (sample_mixture) is the number of EM repetitions;
        // each repetition refits with fresh random initialization and the fit
        // with the highest likelihood is kept. Without -s the C code runs a
        // single fit (apply_mixture_classifier_once).
        int sampleMixture = parseOptionInt(opts, "-s",
                "Invalid sample_mixture: " + opts.get("-s"));
        int trials = Math.max(1, sampleMixture);

        String filebase = opts.getOrDefault("filebase", args.command());

        log.info("Mixture command executed with:");
        log.info("  Filebase: {}", filebase);
        log.info("  Mixture components (-k): {}", numComponents);
        log.info("  EM repetitions (-s): {}", trials);
        log.info("  Epsilon: {}", epsilon);

        // Load vectors from data files
        VectorSet vectorSet = DataLoader.loadVectors(filebase);

        log.info(
                "Running EM algorithm {} time(s) on {} vectors with {} components",
                trials, vectorSet.size(), numComponents);

        // Get actual vector length from first vector in set
        int vectorLength = vectorSet.size() > 0
                ? vectorSet.iterator().next().getLength()
                : 16;

        // Run the EM algorithm; keep the fit with the highest likelihood,
        // mirroring the C robustness test's best-likelihood selection.
        // applyMixtureClassifier picks its own initial centroids from the
        // data (C pick_centroids), so the centroids start empty.
        InfiniteCentroids result = null;
        double bestLikelihood = Double.NEGATIVE_INFINITY;
        for (int trial = 0; trial < trials; trial++) {
            InfiniteCentroids centroids = new InfiniteCentroids(numComponents,
                    vectorLength);
            MixtureClassifier.applyMixtureClassifier(vectorSet, centroids,
                    numComponents);
            double likelihood = MixtureClassifier
                    .mixtureLogLikelihood(vectorSet, centroids);
            if (likelihood > bestLikelihood) {
                bestLikelihood = likelihood;
                result = centroids;
            }
        }

        log.info(
                "EM algorithm complete with {} components, best log-likelihood {}",
                result != null ? result.size() : 0, bestLikelihood);

        // Persist the fitted centroids (default <filebase>.centroids,
        // override with -L)
        String outputFile = opts.getOrDefault("-L", null);
        if (outputFile == null || outputFile.isEmpty()) {
            outputFile = filebase + ".centroids";
        }
        CentroidWriter.save(result, outputFile);
        log.info("Saved {} centroids to {}",
                result != null ? result.size() : 0, outputFile);

        return 0;
    }
}
