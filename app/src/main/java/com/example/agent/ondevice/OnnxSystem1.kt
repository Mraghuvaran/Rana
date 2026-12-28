package com.example.agent.ondevice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.LongBuffer
import java.util.Collections

/**
 * OnnxSystem1 — on-device port of onnx_phone_wrapper.py.
 *
 * Fixed shapes: N=5 questions, L=512 tokens, K=9 options (per-question option counts come from
 * the built sequences, so choice questions with fewer options are sliced correctly).
 *
 * The model file (laya.static.onnx / laya.static.int8.ptq.onnx) lives in the app's external files
 * dir (/sdcard/Android/data/com.personalagent.phoneuse/files/) and is pushed over adb, not bundled
 * in the APK. Tokenizer assets are bundled.
 */
class OnnxSystem1(
    modelPath: String,
    private val tokenizer: PhoneTokenizer,
    /** [choice, score, noul] temperatures from rl_agent_config.json. */
    private val temperatures: FloatArray = floatArrayOf(1.0406f, 1.0290f, 1.0441f),
    enableNnapi: Boolean = false,
    intraOpThreads: Int = 4,
) : AutoCloseable {
    companion object {
        /** Fallbacks used when the model's declared tensor shapes cannot be read. */
        const val DEFAULT_N = 5
        const val DEFAULT_L = 512
        const val DEFAULT_K = 9
    }

    /** Tensor shapes are read from the model itself (supports L=512 and L=256 exports). */
    private val rows: Int
    private val seqLen: Int
    private val maxOpts: Int

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelPath,
        OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(intraOpThreads)
            if (enableNnapi) {
                try {
                    addNnapi()
                } catch (e: Exception) {
                    // NNAPI unavailable on this device/build — fall back to CPU kernels.
                    android.util.Log.w("OnnxSystem1", "NNAPI unavailable: ${e.message}")
                }
            }
        },
    )

    init {
        runCatching { android.util.Log.i("OnnxSystem1", "model=${java.io.File(modelPath).name} threads=$intraOpThreads") }
        fun dim(name: String, idx: Int, fallback: Int): Int = runCatching {
            val info = session.inputInfo[name]!!.info as ai.onnxruntime.TensorInfo
            info.shape[idx].toInt()
        }.getOrDefault(fallback)
        rows = dim("input_ids", 0, DEFAULT_N)
        seqLen = dim("input_ids", 1, DEFAULT_L)
        maxOpts = dim("marker_pos", 1, DEFAULT_K)
    }

    data class Decision(
        val actionType: String,
        val targetElement: String,
        val needsConfirmation: Float,
        val goalAchieved: Float,
        val riskScore: Float,
        val confidence: Float,
        val actionProbabilities: Map<String, Float>,
        val latencyMs: Long,
        /** Time spent building the five questions' token sequences. */
        val tokenizeMs: Long = 0,
        /** Time spent in session.run() — tensor construction plus the forward pass. */
        val runMs: Long = 0,
    )

    /** state = serialized goal+screen text; questions must match the trained template order. */
    fun decide(state: String, questions: List<PhoneQuestion> = LayaQuestions.ALL): Decision {
        val t0 = System.currentTimeMillis()
        val ids = Array(rows) { LongArray(seqLen) { tokenizer.padId.toLong() } }
        val mask = Array(rows) { LongArray(seqLen) }
        val markerPos = Array(rows) { LongArray(maxOpts) }
        val markerMask = Array(rows) { BooleanArray(maxOpts) }
        val qtype = LongArray(rows)
        val optCounts = IntArray(rows)

        for (r in 0 until rows) {
            if (r >= questions.size) break
            val q = questions[r]
            val (seq, markers) = tokenizer.buildSequence(state, q, maxLen = seqLen)
            for (i in 0 until minOf(seq.size, seqLen)) {
                ids[r][i] = seq[i]
                mask[r][i] = 1L
            }
            for (j in markers.indices.take(maxOpts)) {
                markerPos[r][j] = markers[j].toLong()
                markerMask[r][j] = true
            }
            qtype[r] = q.typeId.toLong()
            optCounts[r] = markers.size
        }

        val inputs = HashMap<String, OnnxTensor>(5)
        val logits: Array<FloatArray>
        val latency: Long
        // Split the two costs that scale differently: sequence building is tokenizer
        // work on the CPU, session.run() is the model itself. The benchmark reports
        // them separately so a slow step can be attributed instead of guessed at.
        val tokenizeMs = System.currentTimeMillis() - t0
        try {
            inputs["input_ids"] = OnnxTensor.createTensor(env, ids)
            inputs["attention_mask"] = OnnxTensor.createTensor(env, mask)
            inputs["marker_pos"] = OnnxTensor.createTensor(env, markerPos)
            inputs["marker_mask"] = OnnxTensor.createTensor(
                env,
                Array(rows) { r -> markerMask[r] },
            )
            inputs["qtype"] = OnnxTensor.createTensor(env, LongBuffer.wrap(qtype), longArrayOf(rows.toLong()))

            session.run(Collections.unmodifiableMap(inputs)).use { out ->
                @Suppress("UNCHECKED_CAST")
                logits = out.get("logits").get().value as Array<FloatArray>
                latency = System.currentTimeMillis() - t0
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }

        val pAction = softmax(logits[0], optCounts[0], temperatures[0])
        val pTarget = softmax(logits[1], optCounts[1], temperatures[0])
        val pConfirm = softmax(logits[2], optCounts[2], temperatures[2])
        val pGoal = softmax(logits[3], optCounts[3], temperatures[2])
        val pRisk = softmax(logits[4], optCounts[4], temperatures[1])

        var risk = 0f
        val riskProbabilities = HashMap<String, Float>()
        for (i in pRisk.indices) {
            risk += i * pRisk[i]
            riskProbabilities[LayaQuestions.ACTION_RISK.options.getOrElse(i) { "level_$i" }] = pRisk[i]
        }
        val actionProbabilities = HashMap<String, Float>()
        for (i in pAction.indices) {
            actionProbabilities[questions[0].options.getOrElse(i) { "opt_$i" }] = pAction[i]
        }

        return Decision(
            actionType = questions[0].keys[argmax(pAction)],
            targetElement = questions[1].keys[argmax(pTarget)],
            needsConfirmation = pConfirm.getOrElse(1) { 0f },
            goalAchieved = pGoal.getOrElse(1) { 0f },
            riskScore = risk,
            confidence = pAction[argmax(pAction)],
            actionProbabilities = actionProbabilities,
            latencyMs = latency,
            tokenizeMs = tokenizeMs,
            runMs = latency - tokenizeMs,
        )
    }

    private fun softmax(logits: FloatArray, k: Int, temperature: Float): FloatArray {
        val n = minOf(k, logits.size)
        val z = FloatArray(n) { logits[it] / temperature }
        val max = z.max()
        var sum = 0f
        for (i in 0 until n) {
            z[i] = kotlin.math.exp(z[i] - max)
            sum += z[i]
        }
        for (i in 0 until n) z[i] /= sum
        return z
    }

    private fun argmax(values: FloatArray): Int {
        var best = 0
        for (i in 1 until values.size) if (values[i] > values[best]) best = i
        return best
    }

    override fun close() {
        runCatching { session.close() }
    }
}

/** Minimal tokenizer interface — implemented by [LayaTokenizer]. */
interface PhoneTokenizer {
    val padId: Int
    val clsId: Int
    val sepId: Int
    val maskId: Int
    fun encode(text: String): List<Long>
    fun buildSequence(state: String, q: PhoneQuestion, maxLen: Int): Pair<List<Long>, List<Int>>
}

data class PhoneQuestion(
    val id: String,
    val typeId: Int, // choice=0 score=1 noul=2
    val typeName: String,
    val instruction: String,
    val options: List<String>,
    /** Raw choice keys, index-aligned with [options] (e.g. "tap", "elem_0"). */
    val keys: List<String> = options,
)
