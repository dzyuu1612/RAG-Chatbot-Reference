package com.blueai.rag.chat.locale;

import com.blueai.rag.chat.locale.languages.ArabicLanguage;
import com.blueai.rag.chat.locale.languages.GermanLanguage;
import com.blueai.rag.chat.locale.languages.HindiLanguage;
import com.blueai.rag.chat.locale.languages.ItalianLanguage;
import com.blueai.rag.chat.locale.languages.KhmerLanguage;
import com.blueai.rag.chat.locale.languages.LaoLanguage;
import com.blueai.rag.chat.locale.languages.PortugueseLanguage;
import com.blueai.rag.chat.guard.ProtectedFacts;
import com.blueai.rag.chat.locale.languages.RussianLanguage;
import com.blueai.rag.chat.locale.languages.SpanishLanguage;
import com.blueai.rag.chat.locale.languages.ThaiLanguage;
import com.blueai.rag.chat.locale.languages.TraditionalChineseLanguage;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Offline prose assessment, independent of grounding validation and paid repair decisions. */
public final class OutputLanguageAssessment {
    public enum Result { MATCH, MISMATCH, UNCERTAIN }

    private static final Pattern LATIN_PROSE = Pattern.compile(
            "\\p{IsLatin}[\\p{IsLatin}\\p{M}]*(?:[\\h'’\\-]+\\p{IsLatin}[\\p{IsLatin}\\p{M}]*)*");
    private static final Pattern HAN_PROSE = Pattern.compile("\\p{IsHan}+");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern TECHNICAL_TERMS = Pattern.compile(
            "(?i)(?<![\\p{IsLatin}\\p{N}_])(?:ai|esims?|sim|apn|eid|qr|ios|android|iphone|ipad|gb|mb|tb|usd|vnd|jpy|eur|chf|gbp|cny|krw|rub|twd|hkd|mxn|brl|aud|sgd|cad|inr|lak|khr|sar|aed|qar|kwd|egp|mad|thb|wifi|wi-fi|5g|4g|lte|3g|2g|sms|otp|hotspot|mbps|kbps|iccid|imei|smdp|sm-dp|fup|top-up|topup|unlimited|sandbox|airalo|holafly|saily|nomad|viettel|vinaphone|mobifone|sk\\h+telecom|kt|ntt\\h+docomo|softbank|kddi|singtel|ais|dtac|(?<!\\bdata\\h)roaming|[a-z]{1,3}/a)(?![\\p{IsLatin}\\p{N}_])");
    private static final Pattern ORPHANED_ARABIC_TATWEEL_PROCLITIC = Pattern.compile(
            "(?<![\\p{L}\\p{M}])(?:ال|[وبلفك])\\u0640(?![\\p{L}\\p{M}])");
    private static final Pattern FRENCH_DATA_UNITS = Pattern.compile(
            "(?i)(?<=\\d)\\h*(?:go|mo|to)(?![\\p{IsLatin}\\p{N}_])");
    // These are prose cues, not language votes or a Latin/Han character quota.
    // A statistical guess about a bare brand name is not sufficient to reject an answer.
    private static final Pattern ENGLISH_PROSE = Pattern.compile(
            "\\b(?:please|you|your|we|our|i|my|this|that|these|those|the|is|are|was|were|has|have|cannot|not)\\b"
                    + "|^(?:enable|disable|contact|open|select|choose|install|activate|check|turn|set|restart|scan|enter|provide|visit)\\b"
                    + "|\\bno (?:internet|network|signal)\\b");
    private static final Pattern VIETNAMESE_PROSE = Pattern.compile(
            "\\b(?:ban|hay|vui long|chung toi|cua|khong|duoc|can|muon|trong|cho)\\b"
                    + "|^(?:bat|tat|chon|mo|kiem tra|nhap|quet|cung cap|lien he)\\b");
    private static final Pattern VIETNAMESE_GUIDANCE = Pattern.compile(
            "\\b(?:khong co mang|khong co song|che do may bay|chuyen vung du lieu|cai dat|du lieu di dong|esim du lich|bat duong day nay)\\b");
    private static final Set<String> SHORT_FRENCH = Set.of("oui", "non", "merci", "bonjour", "bonsoir", "d accord");
    private static final Set<String> FRENCH_SHORT_TOKENS = Set.of(
            "a", "de", "du", "des", "en", "et", "ou", "par", "pour", "au", "aux", "le", "la", "les", "un", "une",
            "go", "mo", "to", "jour", "jours", "heure", "heures", "semaine", "semaines", "mois");
    private static final Pattern FRENCH_PROSE = Pattern.compile(
            "\\b(?:veuillez|activez|ouvrez|selectionnez|verifiez|scannez|contactez|choisissez|indiquez|precisez|pouvez|souhaitez|forfait|donnees|votre|notre|vous)\\b");
    private static final Set<String> SHORT_SPANISH = Set.of(
            "hola", "gracias", "muchas gracias", "por favor", "lo siento",
            "buenos dias", "buenas tardes", "buenas noches", "de acuerdo");
    private static final Set<String> SPANISH_SHORT_TOKENS = Set.of(
            "si", "no", "vale", "a", "al", "de", "del", "en", "el", "la", "las", "lo", "los",
            "un", "una", "unos", "unas", "y", "o", "u", "por", "para", "con", "sin",
            "su", "sus", "mi", "mis", "tu", "tus", "dia", "dias", "hora", "horas",
            "semana", "semanas", "mes", "meses", "giga", "gigas", "mega", "megas");
    private static final Pattern SPANISH_PROSE = Pattern.compile(
            "\\b(?:por favor|activa|activar|abra|abre|seleccione|selecciona|verifique|verifica|compruebe|comprueba|escanee|escanea|contacte|contacta|elija|elige|indique|indica|necesita|necesito|puede|puedes|paquete|datos|ajustes|configuracion|itinerancia|nuestro|nuestra|usted|ustedes|desactiva|desactivar|anade|anada|anadir|reinicie|reinicia|reiniciar|conecte|conecta|conectar|ingrese|ingresa|ingresar|moviles|linea|avion|senal)\\b");
    private static final Set<String> SHORT_PORTUGUESE = Set.of(
            "ola", "oi", "obrigado", "obrigada", "muito obrigado", "muito obrigada",
            "por favor", "desculpe", "bom dia", "boa tarde", "boa noite", "de acordo", "com certeza", "tudo bem");
    private static final Set<String> PORTUGUESE_SHORT_TOKENS = Set.of(
            "sim", "nao", "ok", "a", "ao", "aos", "as", "o", "os", "da", "das", "de", "do", "dos",
            "em", "no", "na", "nos", "nas", "um", "uma", "uns", "umas", "e", "ou", "por", "para",
            "com", "sem", "seu", "sua", "seus", "suas", "meu", "minha", "meus", "minhas",
            "teu", "tua", "teus", "tuas", "dia", "dias", "hora", "horas",
            "semana", "semanas", "mes", "meses", "giga", "gigas", "mega", "megas");
    private static final Pattern PORTUGUESE_PROSE = Pattern.compile(
            "\\b(?:por favor|ative|ativar|abra|abre|selecione|seleciona|verifique|verifica|confira|digitalize|leia|contacte|contate|entre em contacto|entre em contato|escolha|escolhe|indique|indica|precisa|preciso|pode|posso|pacote|dados|definicoes|configuracoes|nosso|nossa|voce|voces|desative|desativar|adicione|adicionar|reinicie|reiniciar|ligue|conecte|conectar|insira|inserir|moveis|linha|aviao|sinal|obrigado|obrigada|telemovel|celular|ligacoes|conexoes)\\b");
    private static final Set<String> SHORT_GERMAN = Set.of(
            "hallo", "guten morgen", "guten tag", "guten abend", "servus", "gruss gott", "gruess gott",
            "gruezi", "grueezi", "danke", "vielen dank", "bitte", "gerne", "einverstanden", "alles klar",
            "stimmt", "genau", "entschuldigung", "verstanden", "einstellungen", "aktivierung");
    private static final Set<String> GERMAN_SHORT_TOKENS = Set.of(
            "ja", "nein", "ok", "der", "die", "das", "den", "dem", "des",
            "ein", "eine", "einen", "einem", "einer", "eines",
            "und", "oder", "aber", "mit", "ohne", "fuer", "fur", "von", "vom", "zu", "zum", "zur",
            "bei", "nach", "aus", "auf", "in", "im", "an", "am", "um", "ueber", "uber", "unter", "vor",
            "ist", "sind", "sie", "wir", "ihr", "ich", "du", "es", "nicht", "kein", "keine",
            "tag", "tage", "tagen", "stunde", "stunden", "woche", "wochen", "monat", "monate", "monaten",
            "chf", "franken", "sfr");
    private static final Pattern GERMAN_PROSE = Pattern.compile(
            "\\b(?:bitte|oeffnen|offnen|aktivieren|deaktivieren|auswaehlen|auswahlen|pruefen|prufen|scannen|kontaktieren|angeben|praezisieren|prazisieren|koennen|konnen|moechten|mochten|brauchen|einstellungen|mobilfunk|datenroaming|flugmodus|verbindungen|netzwerke|datenoptionen|leitung|anleitung|gueltigkeit|gultigkeit|rueckerstattung|ruckerstattung|kundenservice|kundendienst|vielen dank|entschuldigung|verfuegbar|verfugbar|kompatibel|funktioniert|unterstuetzung|unterstutzung|hinzufuegen|hinzufugen|neustarten|verbinden|eingeben|unser|unsere|ihre|ihren|ihrer|ihrem|ihnen|gerne|ueber|fuer|diese|diesen|dieser|dieses)\\b");
    private static final Set<String> SHORT_ITALIAN = Set.of(
            "ciao", "buongiorno", "buonasera", "salve", "grazie", "grazie mille", "prego",
            "scusa", "scusi", "per favore", "per cortesia", "d accordo", "va bene", "perfetto",
            "capito", "impostazioni", "attivazione");
    private static final Set<String> ITALIAN_SHORT_TOKENS = Set.of(
            "si", "no", "ok", "certo", "il", "lo", "la", "i", "gli", "le", "un", "uno", "una",
            "e", "ed", "o", "oppure", "ma", "per", "con", "senza", "su", "in", "da", "a", "di",
            "del", "dello", "della", "dei", "degli", "delle", "al", "allo", "alla", "ai", "agli", "alle",
            "dal", "dallo", "dalla", "dai", "dagli", "dalle", "nel", "nello", "nella", "nei", "negli", "nelle",
            "sul", "sullo", "sulla", "sui", "sugli", "sulle", "non", "che",
            "giorno", "giorni", "ora", "ore", "settimana", "settimane", "mese", "mesi",
            "giga", "mega", "euro", "dollari", "dollaro", "franchi", "franco", "chf");
    private static final Pattern ITALIAN_PROSE = Pattern.compile(
            "\\b(?:per favore|per cortesia|attivi|attivare|apra|aprire|selezioni|selezionare|verifichi|verificare|controlli|controllare|scansiona|scansioni|scansionare|contatti|contattare|scelga|scegliere|indichi|indicare|precisi|precisare|puo|possiamo|potrebbe|vorrebbe|abbiamo|pacchetto|pacchetti|dati|impostazioni|configurazione|nostro|nostra|nostri|nostre|suo|suoi|sue|vostro|vostra|disattivi|disattivare|aggiunga|aggiungere|riavvii|riavviare|colleghi|collegare|inserisca|inserire|cellulare|cellulari|mobili|modalita aereo|segnale|grazie mille|scusi|disponibile|disponibili|compatibile|compatibili|funziona|assistenza|validita|rimborso|commutazione|gestione|connessioni|reti|modalita|risposta|affidabile|riprovi|conversazione)\\b");
    private static final Set<String> SHORT_CHINESE = Set.of(
            "好", "好的", "是", "不是", "可以", "不可以", "谢谢", "謝謝", "抱歉", "已取消",
            "確認", "取消", "不客氣", "了解", "早安", "晚安");

    private OutputLanguageAssessment() { }

    /**
     * authorizedTerms are exact names/fact spans supplied by the caller from validated tool or
     * RAG evidence. Quotes, backticks and model-declared identifiers never hide prose. MATCH
     * establishes language only, not fact correctness or source authorization. UNCERTAIN must
     * not be treated as a proven mismatch or trigger an implicit AI call.
     */
    public static Result assess(String text, ReplyLanguagePolicy.State language, List<String> authorizedTerms) {
        if (text == null || text.isBlank() || language == null) return Result.UNCERTAIN;
        String preMasked = "fr-FR".equals(language.code()) ? FRENCH_DATA_UNITS.matcher(text).replaceAll(" ") : text;
        String authorizedMasked = ProtectedFacts.maskAuthorizedTerms(preMasked, authorizedTerms);
        String masked = TECHNICAL_TERMS.matcher(authorizedMasked).replaceAll(m -> " ".repeat(m.group().length()));
        String prose = Normalizer.normalize(stripOrphanedArabicProclitics(preMasked, masked), Normalizer.Form.NFC);
        boolean kana = prose.codePoints().anyMatch(cp -> switch (Character.UnicodeScript.of(cp)) {
            case HIRAGANA, KATAKANA -> true;
            default -> false;
        });
        if (kana && !"ja-JP".equals(language.code())) return Result.MISMATCH;

        boolean frenchTarget = "fr-FR".equals(language.code());
        boolean spanishTarget = "es-ES".equals(language.code());
        boolean portugueseTarget = "pt-PT".equals(language.code());
        boolean germanTarget = "de-DE".equals(language.code());
        boolean italianTarget = "it-IT".equals(language.code());
        boolean thaiTarget = "th-TH".equals(language.code());
        boolean russianTarget = "ru-RU".equals(language.code());
        boolean hindiTarget = "hi-IN".equals(language.code());
        boolean laoTarget = "lo-LA".equals(language.code());
        boolean khmerTarget = "km-KH".equals(language.code());
        boolean arabicTarget = "ar-SA".equals(language.code());
        boolean thai = ThaiLanguage.hasScript(prose);
        boolean lao = LaoLanguage.hasScript(prose);
        boolean khmer = KhmerLanguage.hasScript(prose);
        if (thaiTarget != thai) return Result.MISMATCH;
        if (laoTarget != lao) return Result.MISMATCH;
        if (khmerTarget != khmer) return Result.MISMATCH;
        boolean matched = kana || thaiTarget || laoTarget || khmerTarget;
        if (HindiLanguage.hasScript(prose)) {
            if (!hindiTarget || HindiLanguage.isOtherDevanagariLanguage(prose)) return Result.MISMATCH;
            if (HindiLanguage.isHindi(prose) || HindiLanguage.isGreeting(prose)
                    || HindiLanguage.isPureHindiDevanagari(prose) || HindiLanguage.isNeutralSlot(prose)) {
                matched = true;
            }
        } else if (hindiTarget) {
            return Result.MISMATCH;
        }
        if (ArabicLanguage.hasScript(prose)) {
            if (!arabicTarget || ArabicLanguage.isOtherArabicScriptLanguage(prose)) return Result.MISMATCH;
            if (ArabicLanguage.isArabic(prose) || ArabicLanguage.isPureArabicScript(prose)
                    || ArabicLanguage.isGreeting(prose) || ArabicLanguage.isNeutralSlot(prose)) {
                matched = true;
            }
        } else if (arabicTarget) {
            return Result.MISMATCH;
        }
        if (RussianLanguage.hasCyrillic(prose)) {
            if (!russianTarget || RussianLanguage.isOtherCyrillicLanguage(prose)) return Result.MISMATCH;
            if (RussianLanguage.isRussian(prose) || RussianLanguage.isSlot(prose.strip().toLowerCase(Locale.ROOT))
                    || RussianLanguage.isPureRussianCyrillic(prose)) {
                matched = true;
            }
        } else if (russianTarget) {
            return Result.MISMATCH;
        }
        boolean uncertain = false;
        if (prose.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HANGUL)) {
            if (!"ko-KR".equals(language.code())) return Result.MISMATCH;
            matched = true;
        }
        var latin = LATIN_PROSE.matcher(prose);
        while (latin.find()) {
            String run = latin.group().trim();
            // Assess every bounded window, including prose after a long identifier or list.
            for (int start = 0; start < run.length();) {
                int end = Math.min(start + 1000, run.length());
                if (end < run.length()) {
                    int boundary = run.lastIndexOf(' ', end);
                    if (boundary > start) end = boundary;
                }
                String sample = run.substring(start, end).trim();
                start = end;
                if (sample.isEmpty()) continue;
                String normalized = normalize(sample);
                String detected;
                if (VIETNAMESE_GUIDANCE.matcher(normalized).find()) {
                    detected = "vi";
                } else if (italianTarget && (SHORT_ITALIAN.contains(normalized) || ITALIAN_SHORT_TOKENS.contains(normalized))) {
                    detected = "it-IT";
                } else if (germanTarget && (SHORT_GERMAN.contains(normalized) || GERMAN_SHORT_TOKENS.contains(normalized))) {
                    detected = "de-DE";
                } else if (portugueseTarget && (SHORT_PORTUGUESE.contains(normalized) || PORTUGUESE_SHORT_TOKENS.contains(normalized))) {
                    detected = "pt-PT";
                } else if (spanishTarget && (SHORT_SPANISH.contains(normalized) || SPANISH_SHORT_TOKENS.contains(normalized))) {
                    detected = "es-ES";
                } else if (frenchTarget && (SHORT_FRENCH.contains(normalized) || FRENCH_SHORT_TOKENS.contains(normalized))) {
                    detected = "fr-FR";
                } else if (SHORT_FRENCH.contains(normalized)) {
                    detected = "fr-FR";
                } else if (SHORT_SPANISH.contains(normalized)) {
                    detected = "es-ES";
                } else if (SHORT_PORTUGUESE.contains(normalized)) {
                    detected = "pt-PT";
                } else if (SHORT_GERMAN.contains(normalized)) {
                    detected = "de-DE";
                } else if (SHORT_ITALIAN.contains(normalized)) {
                    detected = "it-IT";
                } else if (portugueseTarget || spanishTarget || frenchTarget || germanTarget || italianTarget
                        || FRENCH_PROSE.matcher(normalized).find()
                        || SPANISH_PROSE.matcher(normalized).find()
                        || PORTUGUESE_PROSE.matcher(normalized).find()
                        || GERMAN_PROSE.matcher(normalized).find()
                        || ITALIAN_PROSE.matcher(normalized).find()) {
                    detected = (portugueseTarget || spanishTarget || frenchTarget || germanTarget || italianTarget)
                            ? LocalLanguageDetector.detectLatinUnfiltered(sample)
                            : LocalLanguageDetector.detectLatin(sample);
                    if ((spanishTarget || portugueseTarget || italianTarget)
                            && ("es-ES".equals(detected) || "pt-PT".equals(detected) || "it-IT".equals(detected))
                            && !language.code().equals(detected)) {
                        Set<String> tokens = LocalLanguageDetector.foldedTokens(sample);
                        long esDistinct = SpanishLanguage.countDistinctCues(tokens);
                        long ptCues = PortugueseLanguage.countCues(tokens);
                        long itCues = ItalianLanguage.countCues(tokens);
                        boolean esOrtho = SpanishLanguage.hasOrthographicCue(sample);
                        boolean ptOrtho = PortugueseLanguage.hasPortugueseOrthographicCue(sample);
                        boolean itOrtho = ItalianLanguage.hasItalianOrthographicCue(sample);
                        if (italianTarget && ((itOrtho && !esOrtho && !ptOrtho)
                                || (!esOrtho && !ptOrtho && itCues > Math.max(esDistinct, ptCues)))) {
                            detected = "it-IT";
                        } else if (spanishTarget && ((esOrtho && !ptOrtho && !itOrtho)
                                || (!ptOrtho && !itOrtho && esDistinct > Math.max(ptCues, itCues)))) {
                            detected = "es-ES";
                        } else if (portugueseTarget && ((ptOrtho && !esOrtho && !itOrtho)
                                || (!esOrtho && !itOrtho && ptCues > Math.max(esDistinct, itCues)))) {
                            detected = "pt-PT";
                        } else if (esDistinct == 0 && ptCues == 0 && itCues == 0 && !esOrtho && !ptOrtho && !itOrtho) {
                            String confirmed = LocalLanguageDetector.confirmTargetLatin(sample, language.code());
                            if (confirmed != null) detected = confirmed;
                        }
                    }
                    if (detected == null && (ENGLISH_PROSE.matcher(normalized).find() || VIETNAMESE_PROSE.matcher(normalized).find()
                            || (!frenchTarget && !spanishTarget && !portugueseTarget && !germanTarget && !italianTarget && isUncapitalizedPhrase(sample)))) {
                        detected = LocalLanguageDetector.detect(sample);
                    }
                    if (detected == null && italianTarget && ItalianLanguage.hasItalianOrthographicCue(sample)) {
                        detected = "it-IT";
                    }
                    if (detected == null && portugueseTarget && PortugueseLanguage.hasPortugueseOrthographicCue(sample)) {
                        detected = "pt-PT";
                    }
                    if (detected == null && spanishTarget && SpanishLanguage.hasOrthographicCue(sample)) {
                        detected = "es-ES";
                    }
                    if (detected == null && germanTarget && GermanLanguage.hasOrthographicCue(sample)) {
                        detected = "de-DE";
                    }
                    if (detected == null && (portugueseTarget || spanishTarget || frenchTarget || germanTarget || italianTarget)) {
                        detected = LocalLanguageDetector.confirmTargetLatin(sample, language.code());
                    }
                    if (detected == null && (portugueseTarget || spanishTarget || italianTarget)
                            && !ENGLISH_PROSE.matcher(normalized).find()
                            && !VIETNAMESE_PROSE.matcher(normalized).find()
                            && !FRENCH_PROSE.matcher(normalized).find()) {
                        Set<String> tokens = LocalLanguageDetector.foldedTokens(sample);
                        long esScore = LocalLanguageDetector.iberianSpanishScore(sample, tokens);
                        long ptScore = LocalLanguageDetector.iberianPortugueseScore(sample, tokens);
                        long itScore = LocalLanguageDetector.italianScore(sample, tokens);
                        boolean romanceOrTargetProse = LocalLanguageDetector.hasIberianCandidate(sample)
                                || (spanishTarget && SPANISH_PROSE.matcher(normalized).find())
                                || (portugueseTarget && PORTUGUESE_PROSE.matcher(normalized).find())
                                || (italianTarget && ITALIAN_PROSE.matcher(normalized).find());
                        if (romanceOrTargetProse) {
                            if (italianTarget && itScore > Math.max(esScore, ptScore)
                                    && !SpanishLanguage.hasOrthographicCue(sample)
                                    && !PortugueseLanguage.hasPortugueseOrthographicCue(sample)) {
                                detected = "it-IT";
                            } else if (portugueseTarget && ptScore > Math.max(esScore, itScore)
                                    && !SpanishLanguage.hasOrthographicCue(sample)
                                    && !ItalianLanguage.hasItalianOrthographicCue(sample)) {
                                detected = "pt-PT";
                            } else if (spanishTarget && esScore > Math.max(ptScore, itScore)
                                    && !PortugueseLanguage.hasPortugueseOrthographicCue(sample)
                                    && !ItalianLanguage.hasItalianOrthographicCue(sample)) {
                                detected = "es-ES";
                            }
                        }
                    }
                } else if (ENGLISH_PROSE.matcher(normalized).find() || VIETNAMESE_PROSE.matcher(normalized).find()
                        || !frenchTarget && !spanishTarget && !portugueseTarget && !germanTarget && !italianTarget && isUncapitalizedPhrase(sample)) {
                    detected = LocalLanguageDetector.detect(sample);
                } else {
                    detected = null;
                }
                if (detected == null) uncertain = true;
                else if (!language.code().equals(detected)) return Result.MISMATCH;
                else matched = true;
            }
        }
        if ("zh-TW".equals(language.code())) {
            if (TraditionalChineseLanguage.hasSimplifiedLeak(prose)) {
                return Result.MISMATCH;
            }
            for (String sentence : prose.split("[。.!?！？।॥។៕؟\\n]+")) {
                StringBuilder hanChars = new StringBuilder();
                var sentenceHan = HAN_PROSE.matcher(sentence);
                while (sentenceHan.find()) hanChars.append(sentenceHan.group());
                String hanSample = hanChars.toString();
                if (hanSample.isEmpty()) continue;
                String detected = SHORT_CHINESE.contains(hanSample) ? "zh-CN"
                        : hanSample.length() >= 2 ? LocalLanguageDetector.detect(hanSample) : null;
                if ("zh-CN".equals(detected)) detected = "zh-TW";
                if (detected == null) {
                    if (!(hanSample.length() == 1 && matched)) uncertain = true;
                } else if (!"zh-TW".equals(detected)) {
                    return Result.MISMATCH;
                } else {
                    matched = true;
                }
            }
            return matched && !uncertain ? Result.MATCH : Result.UNCERTAIN;
        }
        var han = HAN_PROSE.matcher(prose);
        while (han.find()) {
            String sample = han.group();
            // Kanji inside Japanese prose is not independently Chinese prose. Assess the
            // whole CJK run so that a separate Chinese sentence still fails validation.
            if ("ja-JP".equals(language.code()) && kana) {
                int start=han.start(), end=han.end();
                while(start>0 && prose.charAt(start-1)!='。' && isJapaneseText(prose.charAt(start-1))) start--;
                while(end<prose.length() && isJapaneseText(prose.charAt(end))) {
                    boolean stop = prose.charAt(end)=='。';
                    end++;
                    if (stop) break;
                }
                String run=prose.substring(start,end);
                if(run.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp)==Character.UnicodeScript.HIRAGANA
                        || Character.UnicodeScript.of(cp)==Character.UnicodeScript.KATAKANA)) continue;
                // Standalone Kanji headings/names are ambiguous, not proven foreign prose.
                if(sample.length()<5) continue;
            }
            String detected = SHORT_CHINESE.contains(sample) ? "zh-CN"
                    : sample.length() >= 2 ? LocalLanguageDetector.detect(sample) : null;
            if (detected == null) uncertain = true;
            else if (!language.code().equals(detected)) return Result.MISMATCH;
            else matched = true;
        }
        return matched && !uncertain ? Result.MATCH : Result.UNCERTAIN;
    }

    private static String stripOrphanedArabicProclitics(String preMasked, String masked) {
        if (masked.isEmpty()) return masked;
        char[] chars = masked.toCharArray();
        if (preMasked.length() == masked.length()) {
            for (int i = 0; i < chars.length; i++) {
                if (chars[i] != ' ' || Character.isWhitespace(preMasked.charAt(i))) continue;
                int prevIdx = i - 1;
                if (prevIdx >= 0 && chars[prevIdx] == '\u0640') {
                    prevIdx--;
                }
                if (prevIdx >= 1 && chars[prevIdx - 1] == 'ا' && chars[prevIdx] == 'ل'
                        && isProcliticBoundaryBefore(chars, prevIdx - 1)) {
                    java.util.Arrays.fill(chars, prevIdx - 1, i, ' ');
                } else if (prevIdx >= 0 && isArabicSingleProclitic(chars[prevIdx])
                        && isProcliticBoundaryBefore(chars, prevIdx)) {
                    java.util.Arrays.fill(chars, prevIdx, i, ' ');
                }
            }
        }
        return ORPHANED_ARABIC_TATWEEL_PROCLITIC.matcher(new String(chars)).replaceAll(" ");
    }

    private static boolean isArabicSingleProclitic(char ch) {
        return ch == 'و' || ch == 'ب' || ch == 'ل' || ch == 'ف' || ch == 'ك';
    }

    private static boolean isProcliticBoundaryBefore(char[] chars, int index) {
        if (index <= 0) return true;
        int cp = Character.codePointBefore(chars, index);
        return !Character.isLetterOrDigit(cp) && Character.getType(cp) != Character.NON_SPACING_MARK
                && Character.getType(cp) != Character.COMBINING_SPACING_MARK;
    }

    private static boolean isJapaneseText(char value) {
        return switch(Character.UnicodeScript.of(value)) {
            case HAN, HIRAGANA, KATAKANA -> true;
            default -> value=='ー' || value=='々' || value=='。' || value=='、'
                    || value=='・' || value=='「' || value=='」' || value=='（' || value=='）';
        };
    }

    private static String normalize(String text) {
        return MARKS.matcher(Normalizer.normalize(text.toLowerCase(Locale.ROOT).replace("ß", "ss"), Normalizer.Form.NFD))
                .replaceAll("").replace('đ', 'd');
    }

    private static boolean isUncapitalizedPhrase(String sample) {
        String[] words = sample.split("[\\s'’\\-]+");
        if (words.length < 2) return false;
        // Unknown title-cased names remain uncertain until the caller supplies evidence.
        // Ordinary lower-case prose still reaches the offline detector without a phrase list.
        return java.util.Arrays.stream(words).anyMatch(word -> !word.isEmpty()
                && Character.isLowerCase(word.codePointAt(0)));
    }
}
