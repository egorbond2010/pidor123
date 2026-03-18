package com.saturnx.chatmod.detect;

import org.junit.jupiter.api.Test;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;

class TinyOnnxClassifierTest {

    @Test
    void loadsModelAndProducesPrediction() throws Exception {
        TinyOnnxClassifier classifier = new TinyOnnxClassifier();

        try (
                InputStream model = TinyOnnxClassifierTest.class.getResourceAsStream("/chatmod_defaults/chatmod_tiny.onnx");
                InputStream modelData = TinyOnnxClassifierTest.class.getResourceAsStream("/chatmod_defaults/chatmod_tiny.onnx.data");
                InputStream vocab = TinyOnnxClassifierTest.class.getResourceAsStream("/chatmod_defaults/onnx_vocab.txt");
                InputStream labels = TinyOnnxClassifierTest.class.getResourceAsStream("/chatmod_defaults/onnx_labels.json")
        ) {
            assertNotNull(model, "ONNX model should exist in resources");
            assertNotNull(modelData, "ONNX external data should exist in resources");
            assertNotNull(vocab, "Tokenizer vocab should exist in resources");
            assertNotNull(labels, "Label map should exist in resources");

            classifier.load(model, modelData, vocab, labels);
        }

        assertTrue(classifier.isLoaded(), "Classifier should be loaded after successful init");

        TinyOnnxClassifier.Prediction prediction = classifier.predict("привет всем как дела");
        assertNotNull(prediction);
        assertNotNull(prediction.label());
        assertFalse(prediction.label().isBlank(), "Predicted label should not be blank");
        assertTrue(prediction.score() >= 0.0f && prediction.score() <= 1.0f,
                "Predicted score should be a probability in [0, 1]");
    }
}
