package com.saturnx.chatmod.detect;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TinyOnnxClassifierScenariosTest {

    @Test
    void classifiesToxicAndNeutralMessagesReasonably() throws Exception {
        TinyOnnxClassifier classifier = loadClassifier();

        List<String> toxicSamples = List.of(
                "ты тупой клоун и неадекват",
                "иди отсюда, достал уже",
                "я тебя найду после игры",
                "админ полный ноль и позор проекта",
                "попрошайка, опять просишь донат"
        );

        List<String> neutralSamples = List.of(
                "всем привет, как дела",
                "кто идет на ивент через 5 минут",
                "спасибо за помощь в квесте",
                "приятной игры всем на сервере"
        );

        int toxicNonClean = 0;
        for (String sample : toxicSamples) {
            TinyOnnxClassifier.Prediction prediction = classifier.predict(sample);
            if (!"clean".equals(prediction.label())) {
                toxicNonClean++;
            }
        }

        int neutralClean = 0;
        for (String sample : neutralSamples) {
            TinyOnnxClassifier.Prediction prediction = classifier.predict(sample);
            if ("clean".equals(prediction.label())) {
                neutralClean++;
            }
        }

        assertTrue(toxicNonClean >= 3,
                "Model should classify most toxic samples as non-clean (>=3/5), got " + toxicNonClean + "/5");
        assertTrue(neutralClean >= 2,
                "Model should classify at least half neutral samples as clean (>=2/4), got " + neutralClean + "/4");
    }

    private static TinyOnnxClassifier loadClassifier() throws Exception {
        TinyOnnxClassifier classifier = new TinyOnnxClassifier();

        try (
                InputStream model = TinyOnnxClassifierScenariosTest.class.getResourceAsStream("/chatmod_defaults/chatmod_tiny.onnx");
                InputStream modelData = TinyOnnxClassifierScenariosTest.class.getResourceAsStream("/chatmod_defaults/chatmod_tiny.onnx.data");
                InputStream vocab = TinyOnnxClassifierScenariosTest.class.getResourceAsStream("/chatmod_defaults/onnx_vocab.txt");
                InputStream labels = TinyOnnxClassifierScenariosTest.class.getResourceAsStream("/chatmod_defaults/onnx_labels.json")
        ) {
            assertTrue(model != null, "ONNX model should exist in resources");
            assertTrue(modelData != null, "ONNX external data should exist in resources");
            assertTrue(vocab != null, "Tokenizer vocab should exist in resources");
            assertTrue(labels != null, "Label map should exist in resources");
            classifier.load(model, modelData, vocab, labels);
        }

        assertTrue(classifier.isLoaded(), "Classifier should be loaded for scenario tests");
        return classifier;
    }
}
