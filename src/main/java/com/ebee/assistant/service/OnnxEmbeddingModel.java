package com.ebee.assistant.service;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Sentence embeddings (all-MiniLM-L6-v2) computed inside this process, from files already on disk.
 * Nothing is sent anywhere and nothing is downloaded.
 */
public class OnnxEmbeddingModel implements EmbeddingModel, AutoCloseable {

    private static final int MAX_TOKENS = 256;

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final HuggingFaceTokenizer tokenizer;

    public OnnxEmbeddingModel(Path directory) throws IOException, OrtException {
        this.tokenizer = HuggingFaceTokenizer.newInstance(directory.resolve("tokenizer.json"),
                Map.of("truncation", "true", "maxLength", String.valueOf(MAX_TOKENS)));
        this.session = environment.createSession(directory.resolve("model.onnx").toString());
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<Embedding> embeddings = new ArrayList<>();
        for (String text : request.getInstructions()) {
            embeddings.add(new Embedding(vector(text), embeddings.size()));
        }
        return new EmbeddingResponse(embeddings);
    }

    @Override
    public float[] embed(Document document) {
        return vector(document.getText());
    }

    /** Mean of the token vectors, ignoring padding, scaled to length 1. */
    private float[] vector(String text) {
        Encoding encoding = tokenizer.encode(text);
        long[] mask = encoding.getAttentionMask();
        try (OnnxTensor ids = OnnxTensor.createTensor(environment, new long[][] {encoding.getIds()});
             OnnxTensor attention = OnnxTensor.createTensor(environment, new long[][] {mask});
             OnnxTensor types = OnnxTensor.createTensor(environment, new long[][] {encoding.getTypeIds()});
             OrtSession.Result result = session.run(
                     Map.of("input_ids", ids, "attention_mask", attention, "token_type_ids", types))) {
            float[][] tokens = ((float[][][]) result.get(0).getValue())[0];
            float[] sum = new float[tokens[0].length];
            for (int t = 0; t < tokens.length; t++) {
                for (int d = 0; mask[t] == 1 && d < sum.length; d++) {
                    sum[d] += tokens[t][d];
                }
            }
            double norm = 0;
            for (float value : sum) {
                norm += value * value;
            }
            float scale = (float) (1 / Math.max(Math.sqrt(norm), 1e-12));
            for (int d = 0; d < sum.length; d++) {
                sum[d] *= scale;
            }
            return sum;
        } catch (OrtException e) {
            throw new IllegalStateException("Mr. Buzz couldn't read that question.", e);
        }
    }

    @Override
    public void close() throws OrtException {
        session.close();
        tokenizer.close();
    }
}
