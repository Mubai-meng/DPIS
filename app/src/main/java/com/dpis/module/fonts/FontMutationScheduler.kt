package com.dpis.module.fonts

/**
 * Synchronous arbitration and same-thread transaction context for field-rewrite font hooks.
 * Framework adapters own the actual setter; this module owns only the decision contract.
 */
object FontMutationScheduler {
    enum class Action {
        KEEP_CURRENT,
        APPLY,
        OBSERVE,
        PASS_THROUGH,
    }

    class Decision internal constructor(
        private val actionValue: Action,
        private val targetPxValue: Float,
    ) {
        fun action(): Action = actionValue

        fun targetPx(): Float = targetPxValue
    }

    /**
     * Primitive per-thread transaction stack.
     *
     * The previous `ThreadLocal<ArrayDeque<Frame>>` allocated a `Frame` object for
     * every applied mutation (tens of thousands per scroll session) and boxed the
     * generic deque element. `Float.NaN` is a safe "empty" sentinel because a
     * recorded transaction target is always a positive pixel size.
     */
    private class FrameStack {
        private var values = FloatArray(4)
        private var depth = 0

        fun push(targetPx: Float) {
            if (depth == values.size) {
                values = values.copyOf(depth shl 1)
            }
            values[depth++] = targetPx
        }

        fun pop() {
            if (depth > 0) {
                depth--
            }
        }

        fun peek(): Float = if (depth == 0) Float.NaN else values[depth - 1]
    }

    // `decide` runs on every Paint.setTextSize / TextView.setTextSize call and
    // its non-APPLY outcomes carry no target, so share one immutable instance
    // per action instead of allocating a fresh Decision each time. Only APPLY
    // (the mutation path) still allocates.
    private val OBSERVE = Decision(Action.OBSERVE, 0f)
    private val KEEP_CURRENT = Decision(Action.KEEP_CURRENT, 0f)
    private val PASS_THROUGH = Decision(Action.PASS_THROUGH, 0f)

    private val transactionStack: ThreadLocal<FrameStack> =
        ThreadLocal.withInitial<FrameStack> { FrameStack() }

    @JvmStatic
    fun decide(
        incomingPx: Float,
        currentPx: Float,
        targetPx: Float,
        factor: Float,
        strongerDomainOwns: Boolean,
    ): Decision = decide(
        incomingPx,
        currentPx,
        targetPx,
        factor,
        strongerDomainOwns,
        null,
        false,
    )

    @JvmStatic
    fun decide(
        incomingPx: Float,
        currentPx: Float,
        targetPx: Float,
        factor: Float,
        strongerDomainOwns: Boolean,
        transactionTargetPx: Float?,
        alreadyApplied: Boolean,
    ): Decision {
        if (!isScaleFactorActive(factor)
            || incomingPx <= 0f
            || currentPx <= 0f
            || targetPx <= 0f
        ) {
            return OBSERVE
        }
        if (transactionTargetPx != null
            && FontFieldRewriteMath.approximatelyEqual(incomingPx, transactionTargetPx)
        ) {
            return PASS_THROUGH
        }
        if (strongerDomainOwns) {
            return OBSERVE
        }
        if (alreadyApplied) {
            return if (FontFieldRewriteMath.approximatelyEqual(currentPx, incomingPx)) {
                KEEP_CURRENT
            } else {
                OBSERVE
            }
        }
        if (FontFieldRewriteMath.approximatelyEqual(currentPx, targetPx)) {
            return KEEP_CURRENT
        }
        if (FontFieldRewriteMath.approximatelyEqual(incomingPx, targetPx)) {
            return OBSERVE
        }
        return Decision(Action.APPLY, targetPx)
    }

    @JvmStatic
    fun currentTransactionTarget(): Float? = stack().peek().takeUnless { it.isNaN() }

    @Suppress("UNUSED_PARAMETER")
    fun <T> withMutation(targetPx: Float, factor: Float, block: () -> T): T {
        val frames = stack()
        frames.push(targetPx)
        return try {
            block()
        } finally {
            frames.pop()
        }
    }

    private fun stack(): FrameStack = transactionStack.get()!!

    @JvmStatic
    fun resetForHotReload() {
        transactionStack.remove()
    }

    private fun isScaleFactorActive(factor: Float): Boolean =
        factor > 0f && factor != 1.0f
}
