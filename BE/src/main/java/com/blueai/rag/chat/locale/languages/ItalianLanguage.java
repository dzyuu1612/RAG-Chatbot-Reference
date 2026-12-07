package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Italian (it-IT) lexical cues, neutral slot rules, and explicit language switch helpers. */
public final class ItalianLanguage {
    // Strictly Italian-distinctive folded cues; Romance/EN/DE/VI collision tokens (no, si, a, da, in, con,
    // per, su, un, una, uno, la, le, lo, o, e, come, del, al, il, mi, ma, se, non, ok, okay, piano, data,
    // plan, esim, sim, roaming, hotspot, sms, qr, code, budget, mobile, italia, europa, francia, corea,
    // problema, linea, numero, telefono, dispositivo, quanto, costa, economico, economica, compro, continua,
    // cambia, passa, usa, verifica, indica, mostra, limite, persona, mai) are excluded.
    public static final Set<String> WORDS = Set.of(
            "ciao", "buongiorno", "buonasera", "salve", "grazie", "prego", "scusa", "scusi",
            "favore", "perfetto", "accordo",
            "io", "loro", "miei", "nostro", "nostra", "nostri", "nostre", "vostro", "vostra", "vostri", "vostre",
            "questo", "questa", "questi", "queste", "quello", "quella", "quelli", "quelle",
            "degli", "delle", "dello", "della", "dal", "dalla", "dalle", "dallo", "dagli",
            "nel", "nella", "nelle", "nello", "negli", "nell", "sulla", "sulle", "sullo", "sugli", "sull",
            "dove", "perche", "quale", "quali", "quanti", "quante",
            "senza", "dopo", "oppure", "invece", "anche", "molto", "molti", "molte",
            "tutto", "tutti", "tutte", "altro", "altra", "altri", "altre",
            "nessun", "nessuno", "nessuna", "niente",
            "vorrei", "voglio", "desidero", "desidera", "puo", "puoi", "possiamo", "potrei", "potrebbe", "potete",
            "bisogno", "abbiamo", "avete", "sono", "hanno", "funziona", "funzionano", "costano",
            "prezzo", "prezzi", "tariffa", "tariffe", "pacchetto", "pacchetti", "piani",
            "giorno", "giorni", "settimana", "settimane", "mese", "mesi",
            "dati", "illimitato", "illimitata", "illimitati", "illimitate",
            "economici", "economiche", "migliore", "migliori",
            "opzione", "opzioni", "scegliere", "scelgo", "selezionare", "seleziona",
            "comprare", "acquistare", "acquisto", "installare", "installa", "installazione",
            "attivare", "attiva", "attivo", "attivazione", "configurare", "configurazione",
            "impostazioni", "impostare", "connessioni", "connessione", "collegare",
            "scansionare", "scansiona", "aggiungere", "aggiungi", "riavviare", "riavvia",
            "disattivare", "disattiva", "abilitare", "abilita",
            "verificare", "verificate", "controlla", "controlli", "controllare", "apra", "apri", "aprire", "indicare", "mostrami",
            "consiglia", "consigli", "consigliare", "consigliate", "consigliamo", "raccomanda", "raccomandare",
            "aiutare", "aiuti", "aiuto", "aiutarla", "reti", "rete", "segnale", "cellulare", "cellulari", "mobili",
            "modalita", "viaggio", "viaggi", "viaggiare", "viaggiando", "compatibile", "compatibili",
            "disponibile", "disponibili", "copertura", "rimborso", "validita", "scadenza", "durata",
            "rimanente", "rimanenti", "condividere", "ricarica", "ricaricare",
            "assistenza", "istruzioni", "passaggi", "scheda", "linee", "problemi", "persone",
            "errore", "errori", "risposta", "risposte", "domanda", "domande",
            "informazioni", "dettagli", "ulteriori", "maggiori", "condizioni", "paese", "paesi", "destinazione", "destinazioni",
            "spiegare", "spiega", "spieghi", "rispondi", "risponda", "rispondere",
            "parla", "parli", "parlare", "scrivi", "scriva", "scrivere",
            "continuare", "cambiare", "passare", "usare", "utilizzare", "utilizzi",
            "richiesta", "richieste", "troppo", "lunga", "preghiamo", "abbreviare", "messaggio", "messaggi",
            "riprovare", "dispiace", "fornire", "affidabile", "servizio", "clienti", "supporto", "tardi",
            "raggiunto", "utilizzo", "ripristino", "attendere", "istante", "istanti", "velocemente",
            "avviare", "nuova", "attuale", "annullata", "adesso", "compreso", "riformulare", "specificare",
            "meglio", "dispongo", "sufficienti", "certezza", "proseguire", "temporaneamente", "modello",
            "inoltre", "corretta", "corretto", "consultare",
            "italiani", "italiane", "giappone", "svizzera"
    );

    private static final Set<String> GREETINGS = Set.of(
            "ciao", "buongiorno", "buonasera", "salve"
    );

    private static final Set<String> NEUTRAL_WORDS = Set.of(
            "si", "no", "ok", "okay", "grazie", "grazie mille", "d accordo", "va bene", "perfetto", "certo",
            "italia", "giappone", "corea", "corea del sud", "vietnam", "cina", "tailandia", "thailandia",
            "taiwan", "singapore", "malesia", "indonesia", "australia", "europa", "asia",
            "francia", "germania", "spagna", "portogallo", "svizzera", "austria",
            "regno unito", "stati uniti", "usa", "canada", "messico", "brasile",
            "hong kong", "macao", "turchia", "tokyo", "seul", "bangkok", "parigi", "londra",
            "roma", "milano", "venezia", "firenze", "napoli", "zurigo"
    );

    private static final Pattern NEUTRAL_QUANTITY = Pattern.compile(
            "\\d+(?:[.,]\\d+)?\\s*(?:giorn[oi]|settiman[ae]|mes[ei]|or[ae]|gb|mb|tb|giga|mega|eur|usd|chf|euro|dollari|dollaro|franchi|franco)"
    );

    private static final Pattern VIETNAMESE_CHARS = Pattern.compile("[ăđươĂĐƯƠ\\u1EA0-\\u1EF9]");
    private static final Pattern SPANISH_CHARS = Pattern.compile("[ñÑ¿¡]");
    private static final Pattern PORTUGUESE_CHARS = Pattern.compile("[ãõÃÕçÇ]");
    private static final Pattern GERMAN_CHARS = Pattern.compile("[ßẞäöüÄÖÜ]");
    private static final Pattern ITALIAN_ORTHO = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}])(?:\\p{L}+ità|perché|più|già|può|però|sì|così|ciò|lì|\\p{L}*[ìò])(?![\\p{L}\\p{N}])"
    );

    private static final Pattern NEGATED_COMMAND = Pattern.compile(
            "(?:^| )(?:non|senza|mai|niente|nessun|nessuna|invece di|not|don t|dont|do not|never|khong|dung|pas|no|nao|sem|nunca|sin|nicht|kein|keine|keinen|nie|niemals|ohne|statt|anstatt)(?: |$)"
    );

    private static final Pattern NEGATED_ITALIAN_MENTION = Pattern.compile(
            "(?:^| )(?:non|senza|mai|niente|nessun|nessuna|invece di) (?:.* )?(?:in |a |al |all |allo )?(?:italiano|lingua italiana|italian|italien|italienisch|tieng y)\\b"
                    + "|(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas|no|nao|sem|nunca|sin|nicht|kein|keine|keinen|nie|niemals|ohne|statt|anstatt)\\b.*\\b(?:italiano|lingua italiana|italian|italien|italienisch|tieng y)\\b"
                    + "|^(?:non|senza|mai|niente|nessun|nessuna|invece di) "
    );

    private static final String TARGET_LANGUAGES =
            "(italiano|lingua italiana|inglese|vietnamita|cinese semplificato|cinese tradizionale|cinese"
                    + "|coreano|giapponese|francese|spagnolo|castigliano|portoghese|tedesco|russo|tailandese|thailandese|hindi|lao|laotiano|khmer|cambogiano|arabo)";

    private static final String TARGET_LANGUAGES_WITH_THAI =
            "(italiano|lingua italiana|inglese|vietnamita|cinese semplificato|cinese tradizionale|cinese"
                    + "|coreano|giapponese|francese|spagnolo|castigliano|portoghese|tedesco|russo|tailandese|thailandese|thai|hindi|lao|laotiano|khmer|cambogiano|arabo)";

    private static final String ITALIAN_VERBS =
            "(?:(?:per favore |per cortesia )?(?:puoi |potresti |puo |potrebbe |potete |vuoi |vuole )?(?:(?:mi |ci )?)?)?"
                    + "(?:rispondi|risponda|rispondimi|rispondere|rispondermi"
                    + "|parla|parli|parlami|parlare"
                    + "|spiega|spieghi|spiegami|spiegare"
                    + "|scrivi|scriva|scrivimi|scrivere"
                    + "|continua|continui|continuare"
                    + "|passa|passi|passare"
                    + "|cambia|cambi|cambiare"
                    + "|usa|usi|usare|utilizza|utilizzi|utilizzare)";

    private static final String POLITE_SUFFIX = "(?: (?:per favore|per cortesia|grazie|grazie mille))?";

    private static final Pattern ITALIAN_COMMAND_ONLY = Pattern.compile(
            "^(?:" + ITALIAN_VERBS + "(?: (?:per favore|per cortesia))?(?: (?:in|a|al|all|allo))? " + TARGET_LANGUAGES_WITH_THAI
                    + "|(?:per favore |per cortesia )?(?:in |all )?" + TARGET_LANGUAGES
                    + "|(?:per favore |per cortesia )?in (thai)"
                    + "|(thai) per favore)" + POLITE_SUFFIX + "$"
    );

    private static final Pattern ITALIAN_COMMAND_PREFIX = Pattern.compile(
            "^(?:" + ITALIAN_VERBS + "(?: (?:per favore|per cortesia))?(?: (?:in|a|al|all|allo))? " + TARGET_LANGUAGES_WITH_THAI + "\\b"
                    + "|(?:per favore |per cortesia )?(?:in |all )?(?:italiano|lingua italiana)(?: per favore| per cortesia)?\\b"
                    + "|(?:italiano|lingua italiana) per favore\\b)"
    );

    private static final Pattern FOREIGN_TO_ITALIAN_ONLY = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? italian(?: (?:please|thanks))?$"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng y(?: (?:please|nhe|nha|giup minh))?$"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|a l) italien(?: (?:s il vous plait|svp|merci))?$"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|responder|contesta|conteste|contestar|habla|hable|hablar|explica|explique|explicar|escribe|escriba|escribir|continua|continue|continuar|cambia|cambie|cambiar)(?: (?:en|a|al))? italiano(?: (?:por favor|gracias))?$"
                    + "|^(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?(?:responde|responda|responder|fala|fale|falar|explica|explique|explicar|escreve|escreva|escrever|continua|continue|continuar|muda|mude|mudar|troca|troque|trocar)(?: (?:em|para|a))? italiano(?: (?:por favor|obrigado|obrigada))?$"
                    + "|^(?:(?:bitte )?(?:(?:kannst|konntest|koenntest|willst|mochtest|moechtest) du |(?:konnen|koennen|konnten|koennten|wurden|wuerden|mochten|moechten) sie )?(?:(?:mir|uns) )?(?:bitte )?(?:(?:es|das) )?)?(?:antworte|antworten(?: sie)?|beantworte|beantworten(?: sie)?|sprich|sprechen(?: sie)?|rede|reden(?: sie)?|erklare|erklaere|erklaren(?: sie)?|erklaeren(?: sie)?|schreib|schreibe|schreiben(?: sie)?|wechsel|wechsle|wechseln(?: sie)?|fahre|fahren(?: sie)?|mach|mache|machen(?: sie)?|nutze|nutzen(?: sie)?|verwende|verwenden(?: sie)?)(?: (?:mir|uns|es|das))?(?: bitte)?(?: (?:auf|in|ins|zu|zur|zum|mit))? italienisch(?: (?:fort|weiter))?(?: (?:bitte|danke|vielen dank))?$"
                    + "|^(?:italian(?: please| thanks)?|tieng y(?: (?:please|nhe|nha|giup minh))?|(?:en )?italien(?: (?:s il vous plait|svp|merci))?|(?:(?:por favor )?en )?italiano(?: por favor)?|(?:(?:por favor )?em )?italiano(?: por favor)?|(?:(?:bitte )?(?:auf|in) )?italienisch(?: bitte)?)$"
    );

    private static final Pattern FOREIGN_TO_ITALIAN_PREFIX = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? italian\\b"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng y\\b"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|a l) italien\\b"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|responder|contesta|conteste|contestar|habla|hable|hablar|explica|explique|explicar|escribe|escriba|escribir|continua|continue|continuar|cambia|cambie|cambiar)(?: (?:en|a|al))? italiano\\b"
                    + "|^(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?(?:responde|responda|responder|fala|fale|falar|explica|explique|explicar|escreve|escreva|escrever|continua|continue|continuar|muda|mude|mudar|troca|troque|trocar)(?: (?:em|para|a))? italiano\\b"
                    + "|^(?:(?:bitte )?(?:(?:kannst|konntest|koenntest|willst|mochtest|moechtest) du |(?:konnen|koennen|konnten|koennten|wurden|wuerden|mochten|moechten) sie )?(?:(?:mir|uns) )?(?:bitte )?(?:(?:es|das) )?)?(?:antworte|antworten(?: sie)?|beantworte|beantworten(?: sie)?|sprich|sprechen(?: sie)?|rede|reden(?: sie)?|erklare|erklaere|erklaren(?: sie)?|erklaeren(?: sie)?|schreib|schreibe|schreiben(?: sie)?|wechsel|wechsle|wechseln(?: sie)?|fahre|fahren(?: sie)?|mach|mache|machen(?: sie)?|nutze|nutzen(?: sie)?|verwende|verwenden(?: sie)?)(?: (?:mir|uns|es|das))?(?: bitte)?(?: (?:auf|in|ins|zu|zur|zum|mit))? italienisch\\b"
                    + "|^(?:en )?italien\\b"
                    + "|^(?:por favor )?(?:en|em) italiano\\b"
                    + "|^(?:bitte )?(?:auf|in) italienisch\\b"
    );

    private ItalianLanguage() { }

    public static boolean hasVietnameseCharacters(String text) {
        if (text == null || text.isBlank()) return false;
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        return VIETNAMESE_CHARS.matcher(nfc).find();
    }

    public static boolean hasItalianOrthographicCue(String text) {
        if (text == null || text.isBlank()) return false;
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        if (VIETNAMESE_CHARS.matcher(nfc).find()
                || SPANISH_CHARS.matcher(nfc).find()
                || PORTUGUESE_CHARS.matcher(nfc).find()
                || GERMAN_CHARS.matcher(nfc).find()) {
            return false;
        }
        return ITALIAN_ORTHO.matcher(nfc).find();
    }

    public static boolean isGreeting(String normalized) {
        return normalized != null && GREETINGS.contains(normalized);
    }

    public static boolean isNeutralSlot(String normalized) {
        if (normalized == null || normalized.isBlank()) return false;
        return NEUTRAL_WORDS.contains(normalized) || NEUTRAL_QUANTITY.matcher(normalized).matches();
    }

    public static long countCues(Set<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return 0;
        return tokens.stream().filter(WORDS::contains).count();
    }

    public static String request(String raw, String normalized) {
        if (raw == null || normalized == null || normalized.isBlank()) return null;
        String trimmed = Normalizer.normalize(raw, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (NEGATED_COMMAND.matcher(normalized).find() || NEGATED_ITALIAN_MENTION.matcher(trimmed).find()) {
            return null;
        }
        if (FOREIGN_TO_ITALIAN_ONLY.matcher(normalized).matches()) {
            return "it-IT";
        }
        var match = ITALIAN_COMMAND_ONLY.matcher(normalized);
        if (match.matches()) {
            for (int group = 1; group <= match.groupCount(); group++) {
                String target = match.group(group);
                if (target != null) return mapTarget(target);
            }
            return "it-IT";
        }
        return null;
    }

    public static String requestedLanguage(String clause, String command) {
        if (clause == null || command == null || command.isBlank()) return null;
        String trimmed = Normalizer.normalize(clause, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (NEGATED_ITALIAN_MENTION.matcher(command).find() || NEGATED_ITALIAN_MENTION.matcher(trimmed).find()) {
            return null;
        }
        String exact = request(clause, command);
        if (exact != null) return exact;
        if (NEGATED_COMMAND.matcher(command).find()) {
            return null;
        }
        if (FOREIGN_TO_ITALIAN_PREFIX.matcher(command).lookingAt()) {
            return "it-IT";
        }
        var match = ITALIAN_COMMAND_PREFIX.matcher(command);
        if (match.lookingAt()) {
            for (int group = 1; group <= match.groupCount(); group++) {
                String target = match.group(group);
                if (target != null) return mapTarget(target);
            }
            return "it-IT";
        }
        return null;
    }

    private static String mapTarget(String target) {
        if (target == null) return null;
        return switch (target) {
            case "italiano", "lingua italiana" -> "it-IT";
            case "inglese" -> "en";
            case "vietnamita" -> "vi";
            case "cinese", "cinese semplificato" -> "zh-CN";
            case "cinese tradizionale" -> "zh-TW";
            case "coreano" -> "ko-KR";
            case "giapponese" -> "ja-JP";
            case "francese" -> "fr-FR";
            case "spagnolo", "castigliano" -> "es-ES";
            case "portoghese" -> "pt-PT";
            case "tedesco" -> "de-DE";
            case "russo" -> "ru-RU";
            case "tailandese", "thailandese", "thai" -> "th-TH";
            case "hindi" -> "hi-IN";
            case "lao", "laotiano" -> "lo-LA";
            case "khmer", "cambogiano" -> "km-KH";
            case "arabo" -> "ar-SA";
            default -> null;
        };
    }
}
