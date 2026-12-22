package io.github.kwensiu.dpis.fonts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import io.github.kwensiu.dpis.R
import io.github.kwensiu.dpis.fonts.hookdomain.Registry
import io.github.kwensiu.dpis.ui.design.LocalSpacing
import io.github.kwensiu.dpis.ui.design.rememberClickAction
import io.github.kwensiu.dpis.ui.dialog.ConfirmDialogUiTokens
import io.github.kwensiu.dpis.ui.dialog.DialogColumn
import io.github.kwensiu.dpis.ui.dialog.DialogTitle
import io.github.kwensiu.dpis.ui.dialog.ModalDialog
import io.github.kwensiu.dpis.ui.editor.FeedbackTextButton
import io.github.kwensiu.dpis.ui.editor.TextInputFocusBoundary
import io.github.kwensiu.dpis.ui.editor.rememberTextInputFocusBoundary
import io.github.kwensiu.dpis.ui.editor.reportTextInputFocusBounds

/** Edits one hook domain's optional font scale; an empty value follows the app font scale. */
@Composable
internal fun HookDomainScaleDialog(
    domainTitle: String,
    initialPercent: Int?,
    onDismiss: () -> Unit,
    onSubmit: (Int?) -> Unit,
) {
    val focusBoundary = rememberTextInputFocusBoundary()
    ModalDialog(onDismissRequest = onDismiss, imeFocusBoundary = focusBoundary) {
        HookDomainScaleDialogContent(
            domainTitle = domainTitle,
            initialPercent = initialPercent,
            inputFocusBoundary = focusBoundary,
            onCancel = onDismiss,
            onSubmit = onSubmit,
        )
    }
}

@Composable
internal fun HookDomainScaleDialogContent(
    domainTitle: String,
    initialPercent: Int?,
    inputFocusBoundary: TextInputFocusBoundary,
    onCancel: () -> Unit,
    onSubmit: (Int?) -> Unit,
) {
    var input by remember(initialPercent) { mutableStateOf(initialPercent?.toString().orEmpty()) }
    val invalidMessage = stringResource(
        R.string.dialog_font_hook_domain_scale_invalid,
        Registry.MIN_DOMAIN_SCALE_PERCENT,
        Registry.MAX_DOMAIN_SCALE_PERCENT,
    )
    var errorMessage by remember(initialPercent) { mutableStateOf<String?>(null) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    val spacing = LocalSpacing.current
    val cancel = rememberClickAction(onCancel)
    val followGlobal = rememberClickAction { onSubmit(null) }
    val submit = rememberClickAction {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            onSubmit(null)
        } else {
            val percent = trimmed.toIntOrNull()
            if (percent == null || !Registry.isDomainScalePercentValid(percent)) {
                errorMessage = invalidMessage
            } else {
                onSubmit(percent)
            }
        }
    }
    DialogColumn(
        title = {
            DialogTitle(
                stringResource(R.string.dialog_font_hook_domain_scale_title, domainTitle),
                textAlign = TextAlign.Start,
            )
        },
        actions = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    OutlinedButton(
                        onClick = cancel,
                        modifier = Modifier
                            .weight(1f)
                            .height(ConfirmDialogUiTokens.ActionHeight),
                        shape = ConfirmDialogUiTokens.ActionShape,
                    ) {
                        Text(stringResource(R.string.dialog_process_action_confirm_negative))
                    }
                    Button(
                        onClick = submit,
                        modifier = Modifier
                            .weight(1f)
                            .height(ConfirmDialogUiTokens.ActionHeight),
                        shape = ConfirmDialogUiTokens.ActionShape,
                    ) {
                        Text(stringResource(R.string.status_save_button))
                    }
                }
                FeedbackTextButton(
                    onClick = followGlobal,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.dialog_font_hook_domain_scale_follow_global))
                }
            }
        },
    ) {
        Text(
            stringResource(R.string.dialog_font_hook_domain_scale_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(spacing.lg))
        OutlinedTextField(
            value = input,
            onValueChange = { value ->
                if (value.length <= MAX_DOMAIN_SCALE_INPUT_LENGTH && value.all(Char::isDigit)) {
                    input = value
                    errorMessage = null
                }
            },
            label = {
                Text(
                    stringResource(
                        R.string.dialog_font_hook_domain_scale_input_label,
                        Registry.MIN_DOMAIN_SCALE_PERCENT,
                        Registry.MAX_DOMAIN_SCALE_PERCENT,
                    )
                )
            },
            singleLine = true,
            isError = errorMessage != null,
            supportingText = if (errorMessage != null) {
                { Text(errorMessage.orEmpty()) }
            } else null,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .reportTextInputFocusBounds(inputFocusBoundary, DOMAIN_SCALE_INPUT_KEY),
        )
    }
}

private const val DOMAIN_SCALE_INPUT_KEY = "font-hook-domain-scale"
private const val MAX_DOMAIN_SCALE_INPUT_LENGTH = 3
