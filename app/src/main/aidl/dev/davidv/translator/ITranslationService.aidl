// Client contract for https://github.com/DavidVentura/offline-translator (plain text only).
package dev.davidv.translator;

import dev.davidv.translator.ITranslationCallback;

interface ITranslationService {
    void translate(String text, String source, String target, ITranslationCallback result);
}
