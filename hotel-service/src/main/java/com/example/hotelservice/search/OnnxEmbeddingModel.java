package com.example.hotelservice.search;

import ai.djl.sentencepiece.SpProcessor;
import ai.djl.sentencepiece.SpTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * multilingual-e5-small on ONNX Runtime. SentencePiece replaces the model's Hugging Face tokenizer, which needs about
 * 400 MB more memory for the same token ids.
 */
public final class OnnxEmbeddingModel implements EmbeddingModel {
    static final int MAX_TOKENS = 512;
    private static final long START = 0;
    private static final long END = 2;
    private static final long UNKNOWN = 3;

    private final String version;
    private final SpTokenizer tokenizer;
    private final SpProcessor pieces;
    private final OrtEnvironment environment;
    private final OrtSession session;

    public OnnxEmbeddingModel(Path folder) throws IOException, OrtException {
        version = Files.readString(folder.resolve("version.txt")).strip();
        environment = OrtEnvironment.getEnvironment();
        try (var options = new OrtSession.SessionOptions()) {
            // The container has one CPU: more threads only wait for each other. No arena, so buffers are returned.
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setCPUArenaAllocator(false);
            options.setMemoryPatternOptimization(false);
            session = environment.createSession(folder.resolve("model.onnx").toString(), options);
        }
        try {
            tokenizer = new SpTokenizer(folder.resolve("sentencepiece.bpe.model"));
            pieces = tokenizer.getProcessor();
        } catch (IOException | RuntimeException | LinkageError e) {
            session.close();
            throw e;
        }
    }

    @Override
    public String version() {
        return version;
    }

    @Override
    public float[] embed(String text) {
        long[] ids = tokenIds(text);
        long[] shape = {1, ids.length};
        long[] mask = new long[ids.length];
        Arrays.fill(mask, 1);
        try (var idTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), shape);
             var maskTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(mask), shape);
             var typeTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(new long[ids.length]), shape)) {
            var inputs = Map.of("input_ids", idTensor, "attention_mask", maskTensor, "token_type_ids", typeTensor)
                    .entrySet().stream().filter(e -> session.getInputNames().contains(e.getKey()))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            try (var output = session.run(inputs)) {
                return meanUnitVector(((OnnxTensor) output.get(0)).getFloatBuffer(), ids.length);
            }
        } catch (OrtException e) {
            throw new IllegalStateException("Embedding failed", e);
        }
    }

    long[] tokenIds(String text) {
        return modelIds(pieces.encode(Normalizer.normalize(text, Normalizer.Form.NFKC)));
    }

    /** The model's vocabulary is SentencePiece's shifted by one, with its own ids for the special tokens. */
    static long[] modelIds(int[] pieceIds) {
        int kept = Math.min(pieceIds.length, MAX_TOKENS - 2);
        long[] ids = new long[kept + 2];
        ids[0] = START;
        for (int i = 0; i < kept; i++) ids[i + 1] = pieceIds[i] == 0 ? UNKNOWN : pieceIds[i] + 1L;
        ids[kept + 1] = END;
        return ids;
    }

    static float[] meanUnitVector(FloatBuffer tokens, int count) {
        double[] sum = new double[DIMENSIONS];
        for (int token = 0; token < count; token++)
            for (int i = 0; i < DIMENSIONS; i++) sum[i] += tokens.get(token * DIMENSIONS + i);
        double length = Math.sqrt(Arrays.stream(sum).map(v -> v * v).sum());
        if (!(length > 0)) throw new IllegalStateException("Embedding has no direction");
        float[] vector = new float[DIMENSIONS];
        for (int i = 0; i < DIMENSIONS; i++) vector[i] = (float) (sum[i] / length);
        return vector;
    }

    @Override
    public void close() {
        tokenizer.close();
        try {
            session.close();
        } catch (OrtException e) {
            throw new IllegalStateException("Closing the embedding model failed", e);
        }
    }
}
