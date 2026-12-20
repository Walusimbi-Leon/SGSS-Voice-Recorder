import sys

root = sys.argv[1]
base = f"{root}/commons/src/main/kotlin/org/fossify/commons"


def replace_exact(path, old, new):
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()
    assert old in text, f"Target snippet not found in {path}:\n{old}"
    text = text.replace(old, new, 1)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    print(f"Patched: {path}")


# 1. Remove fake-app warning in BaseSimpleActivity.onCreate() and startCustomizationActivity()
bsa = f"{base}/activities/BaseSimpleActivity.kt"
replace_exact(
    bsa,
    '        if (!packageName.startsWith("org.fossify.", true)) {\n'
    '            if ((0..50).random() == 10 || baseConfig.appRunCount % 100 == 0) {\n'
    '                showModdedAppWarning()\n'
    '            }\n'
    '        }',
    '',
)
replace_exact(
    bsa,
    '        if (!packageName.contains("yfissof".reversed(), true)) {\n'
    '            if (baseConfig.appRunCount > 100) {\n'
    '                showModdedAppWarning()\n'
    '                return\n'
    '            }\n'
    '        }',
    '',
)

# 2. Ensure SD card / OTG / Android/data SAF dialogs work for custom applicationId (org.sgss.voicerecorder)
replace_exact(
    bsa,
    '        return if (!packageName.startsWith("org.fossify")) {\n'
    '            callback(true)\n'
    '            false\n'
    '        } else if (isShowingSAFDialog(path) || isShowingOTGDialog(path)) {',
    '        return if (isShowingSAFDialog(path) || isShowingOTGDialog(path)) {',
)
replace_exact(
    bsa,
    '        return if (!packageName.startsWith("org.fossify")) {\n'
    '            callback(true)\n'
    '            false\n'
    '        } else if (isShowingSAFDialogSdk30(path, showRationale)) {',
    '        return if (isShowingSAFDialogSdk30(path, showRationale)) {',
)
replace_exact(
    bsa,
    '        return if (!packageName.startsWith("org.fossify")) {\n'
    '            callback(true)\n'
    '            false\n'
    '        } else if (isShowingSAFCreateDocumentDialogSdk30(path)) {',
    '        return if (isShowingSAFCreateDocumentDialogSdk30(path)) {',
)
replace_exact(
    bsa,
    '        return if (!packageName.startsWith("org.fossify")) {\n'
    '            callback(true)\n'
    '            false\n'
    '        } else if (isShowingAndroidSAFDialog(path, openInSystemAppAllowed)) {',
    '        return if (isShowingAndroidSAFDialog(path, openInSystemAppAllowed)) {',
)

# 3. Allow color customization for custom applicationId
replace_exact(
    f"{base}/activities/CustomizationActivity.kt",
    '        if (!packageName.startsWith("org.fossify.", true) && baseConfig.appRunCount > 50) {\n'
    '            finish()\n'
    '            return\n'
    '        }',
    '',
)

# 4. Make showModdedAppWarning() a no-op
replace_exact(
    f"{base}/extensions/Activity.kt",
    'fun BaseSimpleActivity.showModdedAppWarning() {\n'
    '    val label =\n'
    '        "You are using a fake version of the app. For your own safety " +\n'
    '                "download the original one from www.fossify.org. Thanks"\n'
    '    ConfirmationDialog(\n'
    '        activity = this,\n'
    '        message = label,\n'
    '        positive = R.string.ok,\n'
    '        negative = 0\n'
    '    ) {\n'
    '        launchViewIntent(DEVELOPER_PLAY_STORE_URL)\n'
    '    }\n'
    '}',
    'fun BaseSimpleActivity.showModdedAppWarning() {\n'
    '    // Removed upstream package-name restriction for SGSS builds\n'
    '}',
)

# 5. Make Compose fakeVersionCheck() a no-op
replace_exact(
    f"{base}/compose/extensions/ActivityExtensions.kt",
    'fun Context.fakeVersionCheck(\n'
    '    showConfirmationDialog: () -> Unit\n'
    ') {\n'
    '    if (!packageName.startsWith("org.fossify.", true)) {\n'
    '        if ((0..50).random() == 10 || baseConfig.appRunCount % 100 == 0) {\n'
    '            showConfirmationDialog()\n'
    '        }\n'
    '    }\n'
    '}',
    'fun Context.fakeVersionCheck(\n'
    '    showConfirmationDialog: () -> Unit\n'
    ') {\n'
    '    // Removed upstream package-name restriction for SGSS builds\n'
    '}',
)

# 6. Disable upstream Fossify donation/rating popup
sp = f"{base}/extensions/SupportPrompt.kt"
with open(sp, "w", encoding="utf-8") as f:
    f.write(
        "package org.fossify.commons.extensions\n\n"
        "import android.app.Activity\n\n"
        "internal fun Activity.showAutomaticSupportPromptIfEligible() {\n"
        "    // Disabled upstream Fossify support prompt for SGSS builds\n"
        "}\n"
    )
print(f"Patched: {sp}")
