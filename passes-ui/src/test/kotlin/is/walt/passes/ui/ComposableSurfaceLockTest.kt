package `is`.walt.passes.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.ui.theme.DisplayFace
import org.junit.Test
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Pins the parameter-shape discipline of the trust-claim-bearing composables (ADR
 * 0003 D5). These shape constraints ARE the trust contract: a future refactor that
 * adds `enabled: Boolean = false` to `ExpiredOverlay`, or `skipConfirmation: Boolean = false`
 * to a security sheet, would silently weaken the claim documented in TRUST_CLAIMS.md.
 *
 * Goes through Java reflection because the Compose compiler plugin breaks the
 * Kotlin-reflection round-trip for top-level `@Composable` functions
 * (`KClass.staticFunctions` returns empty for these). We therefore enumerate
 * `Method.parameterTypes` and filter out the two synthetic trailing parameters
 * Compose appends (`Composer` and `int $changed`, plus optional `int $changed1`
 * for high-arity functions).
 *
 * The test locks the *user-visible parameter count*, not parameter names. That gives
 * a reviewer-friendly fail on adding any new parameter — the contract is "exactly
 * these N parameters, in this order" — without depending on parameter-name
 * preservation across Kotlin / JVM compilation modes.
 */
class ComposableSurfaceLockTest {

    @Test
    fun expiredOverlayHasExactlyThreeUserVisibleParameters() {
        // (state, locale, modifier) — D5: no `enabled`, no `suppress`.
        assertUserVisibleParamCount("ExpiredOverlayKt", "ExpiredOverlay", expected = 3)
    }

    @Test
    fun b3UrlConfirmSheetHasExactlySixUserVisibleParameters() {
        // (intent, passType, telemetry, onConfirm, onDismiss, emphasisStyle). The
        // sixth parameter is the wpass-48v opt-in layout switch (B3EmphasisStyle:
        // Container | DomainHero); both layouts display the verbatim target and
        // fire identical telemetry. D5 still forbids a `skipConfirmation` parameter.
        assertUserVisibleParamCount("SecuritySheetsKt", "B3UrlConfirmSheet", expected = 6)
    }

    @Test
    fun phoneConfirmSheetHasExactlySixUserVisibleParameters() {
        // (intent, passType, telemetry, onConfirm, onDismiss, emphasisStyle) — same shape
        // as B3UrlConfirmSheet. No color/tint parameter: ADR 0003 D4 keeps the sheets on
        // the host theme so no pass- or consumer-chosen color can dim the cancel button.
        assertUserVisibleParamCount("SecuritySheetsKt", "PhoneConfirmSheet", expected = 6)
    }

    @Test
    fun emailConfirmSheetHasExactlySixUserVisibleParameters() {
        // (intent, passType, telemetry, onConfirm, onDismiss, emphasisStyle) — same shape
        // and the same no-color rule as the phone sheet above.
        assertUserVisibleParamCount("SecuritySheetsKt", "EmailConfirmSheet", expected = 6)
    }

    @Test
    fun passFrontHasExactlyTenUserVisibleParameters() {
        // (pass, signatureStatus, telemetry, modifier, locale, userLabel, nowEpochMillis, showSignatureBadge,
        // showExpiredOverlay, imageCache). None sets a band, an expiry state or which images draw (ADR 0003 D5).
        assertUserVisibleParamCount("PassFrontKt", "PassFront", expected = 10)
    }

    @Test
    fun passFrontsImageCacheIsTheHostsPassImageCache() {
        // The cache holds only what the kernel's own decodes gave; no parameter hands the face a bitmap.
        val typeNames = findComposable("PassFrontKt", "PassFront").parameterTypes.map { it.simpleName }

        assertThat(typeNames).contains("PassImageCache")
        assertThat(typeNames).containsNoneOf("Bitmap", "ImageBitmap", "Painter", "ImageBytes")
    }

    @Test
    fun passesThemeTakesTheSemanticsADisplayFaceAndTheContent() {
        // The display face reaches the pass face this way alone, so it adds no PassFront parameter (ADR 0003).
        val theme = findComposable("theme.PassesThemeKt", "PassesTheme")
        val typeNames = theme.parameterTypes.map { it.simpleName }.takeWhile { it != "Composer" }

        assertThat(typeNames).containsExactly("PassesSemantics", "DisplayFace", "Function2").inOrder()
    }

    @Test
    fun aDisplayFaceHoldsAStyleAndAPredicateAndNothingElse() {
        // A third property would be one more thing a host's face hands the pass face.
        val face = DisplayFace::class.java
        // Compose adds a static stability marker to the class; what an instance holds is its own fields.
        val held = face.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.map { it.type.simpleName }

        assertThat(held).containsExactly("TextStyle", "Function1")
        assertThat(face.constructors.filterNot { it.isSynthetic }).hasSize(1)
    }

    @Test
    fun passBackHasExactlySevenUserVisibleParameters() {
        // (pass, locale, onUrlIntent, onPhoneIntent, onEmailIntent, telemetry, modifier).
        // D5 also requires the three intent callbacks to be non-defaulted; that's
        // structurally enforced because they have no default expressions in source.
        assertUserVisibleParamCount("PassBackKt", "PassBack", expected = 7)
    }

    @Test
    fun boundedImageHasExactlySixUserVisibleParameters() {
        // (bytes, contentDescription, telemetry, modifier, bounds, cache). D5: no nullable
        // `bounds`, no parameter that reaches the source ceiling, and no way to hand in pixels.
        assertUserVisibleParamCount("BoundedImageKt", "BoundedImage", expected = 6)
    }

    @Test
    fun boundedImageBoundsParameterIsTheImageRenderBoundsType() {
        // Belt: locking the count guarantees no extra params; suspenders: confirm the
        // bounds parameter is in fact the strong type, not e.g. a nullable.
        val method = findComposable("BoundedImageKt", "BoundedImage")
        val typeNames = method.parameterTypes.map { it.simpleName }
        assertThat(typeNames).contains("ImageRenderBounds")
    }

    @Test
    fun securitySheetsAllAcceptUiTelemetryGuard() {
        listOf("B3UrlConfirmSheet", "PhoneConfirmSheet", "EmailConfirmSheet").forEach { name ->
            val method = findComposable("SecuritySheetsKt", name)
            val typeNames = method.parameterTypes.map { it.simpleName }
            assertWithMessage("$name must declare a UiTelemetryGuard parameter")
                .that(typeNames)
                .contains("UiTelemetryGuard")
        }
    }

    @Test
    fun barcodeCreateConfirmSheetHasExactlyFourUserVisibleParameters() {
        // (payloadKind, telemetry, onConfirm, onCancel). Adding any further parameter
        // (a "skipConfirmation" / per-arm silence flag, an override for the kind
        // dimension) would weaken the wpass-lzi.9 trust posture and is what this
        // lock exists to prevent.
        assertUserVisibleParamCount(
            "BarcodeCreateConfirmSheetKt",
            "BarcodeCreateConfirmSheet",
            expected = 4,
        )
    }

    @Test
    fun barcodeCreateConfirmSheetAcceptsUiTelemetryGuard() {
        val method = findComposable("BarcodeCreateConfirmSheetKt", "BarcodeCreateConfirmSheet")
        val typeNames = method.parameterTypes.map { it.simpleName }
        assertWithMessage("BarcodeCreateConfirmSheet must declare a UiTelemetryGuard parameter")
            .that(typeNames)
            .contains("UiTelemetryGuard")
    }

    @Test
    fun passImportConfirmHasExactlySevenUserVisibleParameters() {
        // (pass, signatureStatus, telemetry, onConfirm, onDismiss, modifier, locale).
        // No `enabled`, no `skipConfirmation`, no `showTrustCaption` — drift here is a
        // trust-claim regression (decision-wlt-0tn-q1 1a).
        assertUserVisibleParamCount("PassImportConfirmKt", "PassImportConfirm", expected = 7)
    }

    @Test
    fun passImportConfirmAcceptsUiTelemetryGuard() {
        val method = findComposable("PassImportConfirmKt", "PassImportConfirm")
        val typeNames = method.parameterTypes.map { it.simpleName }
        assertWithMessage("PassImportConfirm must declare a UiTelemetryGuard parameter")
            .that(typeNames)
            .contains("UiTelemetryGuard")
    }

    @Test
    fun passImportRejectionSheetHasExactlyThreeUserVisibleParameters() {
        // (kind, telemetry, onDismiss). The sheet is dismiss-only by design (no Save /
        // Open / Anyway button); a future addition of a fourth callback would be a
        // policy change to the lenient-with-disclosure signature stance.
        assertUserVisibleParamCount("PassImportRejectionKt", "PassImportRejectionSheet", expected = 3)
    }

    @Test
    fun scannableCardScreenHasExactlyFourUserVisibleParameters() {
        // (card, modifier, showLabel, faceTint). showLabel gates the label only and faceTint the
        // card face only: a parameter that hid the code or payload, or recoloured the panel, is a breach.
        assertUserVisibleParamCount(
            "ScannableCardScreenKt",
            "ScannableCardScreen",
            expected = 4,
        )
    }

    @Test
    fun scannableCodePanelHasExactlyThreeUserVisibleParameters() {
        // (card, modifier, showReadback). showReadback hides the payload text only: a parameter that hid the
        // code, tinted the panel or took a payload no validator built is a breach.
        assertUserVisibleParamCount("ScannableCodePanelKt", "ScannableCodePanel", expected = 3)
    }

    @Test
    fun scannableCodePanelTakesAValidatedCardAndNoColour() {
        // Every parameter ahead of the Composer: a Color compiles to a long, a raw payload to a String, and a
        // line cap to an int, which the count above would take for one of Compose's own.
        val panel = findComposable("ScannableCodePanelKt", "ScannableCodePanel")
        val typeNames = panel.parameterTypes.map { it.simpleName }.takeWhile { it != "Composer" }

        assertThat(typeNames).containsExactly("ScannableCard", "Modifier", "boolean").inOrder()
    }

    @Test
    fun compactCodeViewHasExactlyFourUserVisibleParameters() {
        // (payload, format, modifier, contentDescription). Mechanism only: no label, eyebrow,
        // caption or signature affordance can compose inside it.
        assertUserVisibleParamCount("CompactCodeViewKt", "CompactCodeView", expected = 4)
    }

    @Test
    fun lockedSurfacesHaveNoOverloads() {
        // An overload could add a parameter that the count locks miss.
        listOf(
            "ScannableCardScreenKt" to "ScannableCardScreen",
            "ScannableCodePanelKt" to "ScannableCodePanel",
            // An overload adding chrome would dilute the mechanism-only shape.
            "CompactCodeViewKt" to "CompactCodeView",
            "BoundedImageKt" to "BoundedImage",
            "theme.PassesThemeKt" to "PassesTheme",
        ).forEach { (file, name) ->
            val klass = Class.forName("is.walt.passes.ui.$file")
            val matches = klass.declaredComposableOverloads(name)
            assertWithMessage("$name should have exactly one declared overload")
                .that(matches.size)
                .isEqualTo(1)
        }
    }

    @Test
    fun passImportRejectionSheetAcceptsParseFailureKindAndUiTelemetryGuard() {
        val method = findComposable("PassImportRejectionKt", "PassImportRejectionSheet")
        val typeNames = method.parameterTypes.map { it.simpleName }
        assertWithMessage("PassImportRejectionSheet must declare a ParseFailureKind parameter")
            .that(typeNames)
            .contains("ParseFailureKind")
        assertWithMessage("PassImportRejectionSheet must declare a UiTelemetryGuard parameter")
            .that(typeNames)
            .contains("UiTelemetryGuard")
    }

    // -- helpers -------------------------------------------------------------------

    private fun findComposable(fileClassSimpleName: String, methodName: String): Method {
        val klass = Class.forName("is.walt.passes.ui.$fileClassSimpleName")
        return klass.declaredComposableOverloads(methodName)
            .maxByOrNull { it.parameterCount }
            ?: error("Composable $fileClassSimpleName.$methodName not found")
    }

    /**
     * Source-declared overloads of [methodName]. The `-<hash>` suffix is Kotlin's
     * value-class name mangling (`PassFront-I15CzMI`); the synthetic filter drops the
     * `$default` bridge that mangling would otherwise smuggle in under that same prefix,
     * with an inflated parameter count.
     */
    private fun Class<*>.declaredComposableOverloads(methodName: String): List<Method> =
        methods.filter { (it.name == methodName || it.name.startsWith("$methodName-")) && !it.isSynthetic }

    private fun userVisibleParameterCount(method: Method): Int {
        // Compose appends `Composer $composer` and `int $changed` (and `int $changed1`
        // for high-arity functions). Strip them by their JVM type names.
        val params = method.parameterTypes
        var count = params.size
        // Walk backwards stripping Composer and int parameters that are clearly
        // Compose-synthetic. We stop at the first parameter that is neither Composer
        // nor a primitive int.
        var i = params.lastIndex
        while (i >= 0) {
            val t = params[i]
            val isComposer = t.name == "androidx.compose.runtime.Composer"
            val isInt = t.name == "int"
            if (!isComposer && !isInt) break
            count--
            i--
        }
        // The very-last user-visible parameter could legitimately be an `Int`
        // (e.g. PassFront accepts `nowEpochMillis: Long`, not Int — so this is safe
        // for our composables). If a future composable adds a trailing `Int` arg,
        // re-anchor the strip on the Composer parameter only.
        return count
    }

    private fun assertUserVisibleParamCount(
        fileClassSimpleName: String,
        methodName: String,
        expected: Int,
    ) {
        val method = findComposable(fileClassSimpleName, methodName)
        val actual = userVisibleParameterCount(method)
        assertWithMessage(
            "$methodName user-visible parameter count drifted; review ADR 0003 D5 " +
                "before changing this number. Full method signature: $method",
        )
            .that(actual)
            .isEqualTo(expected)
    }
}
