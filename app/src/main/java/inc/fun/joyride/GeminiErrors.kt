package inc.`fun`.joyride

/** Reduce a refusal to a local constant. The service's text can echo the request, so it never travels further. */
internal object GeminiErrors {
    /** `code` is an HTTP status or a WebSocket close code. */
    fun category(code: Int, reason: String?): String {
        val text = reason.orEmpty().lowercase()
        fun has(vararg words: String) = words.any { it in text }
        return when {
            has("api key", "api_key", "unauthenticated", "permission denied", "permission_denied", "credential") -> "key"
            // The project has no money or no billing. Every model shares it, so another one can't help.
            // The ordinary quota message also says "plan and billing details", so that word alone means nothing.
            code == 402 || has("prepay", "payment_required", "credit balance", "credits are depleted", "billing account",
                "billing is disabled", "disabled billing", "enable billing") -> "billing"
            code == 429 || has("quota", "resource_exhausted", "resource exhausted", "resource has been exhausted",
                "exhausted", "rate limit", "rate_limit", "billing", "credits") -> "limit"
            code == 401 || code == 403 -> "key"
            code == 404 || (has("model") && has("not found", "not supported", "no longer", "not available")) -> "model"
            code == 1007 || code == 400 || has("invalid argument", "invalid_argument", "unknown name") -> "invalid"
            else -> ""
        }
    }
}
