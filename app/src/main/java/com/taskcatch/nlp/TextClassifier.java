package com.taskcatch.nlp;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import opennlp.tools.doccat.DoccatFactory;
import opennlp.tools.doccat.DoccatModel;
import opennlp.tools.doccat.DocumentCategorizerME;
import opennlp.tools.doccat.DocumentSample;
import opennlp.tools.util.ObjectStreamUtils;
import opennlp.tools.util.TrainingParameters;

/** Maximum-entropy text classifier (Apache OpenNLP) trained on the device. */
final class TextClassifier {

    interface Featurizer { String[] features(String text); }

    private final Featurizer featurizer;
    private final DocumentCategorizerME model;

    TextClassifier(List<TrainingSample> samples, Featurizer featurizer, int iterations) {
        this.featurizer = featurizer;
        List<DocumentSample> documents = new ArrayList<>();
        for (TrainingSample sample : samples) {
            documents.add(new DocumentSample(sample.label, featurizer.features(sample.text)));
        }
        TrainingParameters parameters = TrainingParameters.defaultParams();
        parameters.put(TrainingParameters.ITERATIONS_PARAM, iterations);
        parameters.put(TrainingParameters.CUTOFF_PARAM, 1);
        parameters.put("PrintMessages", false);
        try {
            DoccatModel trained = DocumentCategorizerME.train("en",
                    ObjectStreamUtils.createObjectStream(documents), parameters, new DoccatFactory());
            model = new DocumentCategorizerME(trained);
        } catch (IOException e) {
            throw new IllegalStateException("Could not train the text classifier", e);
        }
    }

    /** Probability for every label. */
    synchronized Map<String, Double> scores(String text) {
        double[] outcomes = model.categorize(featurizer.features(text));
        Map<String, Double> scores = new LinkedHashMap<>();
        for (int i = 0; i < outcomes.length; i++) scores.put(model.getCategory(i), outcomes[i]);
        return scores;
    }
}
