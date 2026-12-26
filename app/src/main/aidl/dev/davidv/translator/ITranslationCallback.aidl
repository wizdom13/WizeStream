// Client contract for https://github.com/DavidVentura/offline-translator (plain text only).
package dev.davidv.translator;

import dev.davidv.translator.TranslationError;

oneway interface ITranslationCallback {
    void onTranslationResult(String text);
    void onTranslationError(in TranslationError error);
}
