package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** German (de-DE) lexical cues, neutral slot rules, and explicit language switch helpers. */
public final class GermanLanguage {
    // Strictly German-distinctive folded cues; EN/Romance/VI collision tokens (fur, die, was, war, will,
    // hat, bin, tag, den, dem, das, des, um, uber, tarif, land, option, maximal, mobile, budget, plan,
    // data, in, an, am, im, so, ok, ja, nein, esim, sim, roaming, hotspot, sms, gut, man, handy, problem,
    // probleme, japan, vietnam, thailand, china) are excluded.
    public static final Set<String> WORDS = Set.of(
            "hallo", "guten", "morgen", "abend", "servus", "danke", "vielen", "bitte",
            "ich", "sie", "wir", "ihr", "ihnen", "mir", "mich", "mein", "meine", "meinen", "meinem", "meiner",
            "ihre", "ihren", "ihrem", "ihrer", "unser", "unsere", "unseren",
            "ein", "eine", "einen", "einem", "einer", "der", "und", "oder", "nicht", "kein", "keine", "keinen",
            "ist", "sind", "mit", "ohne", "auf", "aus", "bei", "nach", "von", "vom", "zu", "zum", "zur",
            "fuer", "ueber", "unter", "vor", "zwischen", "wie", "wo", "wann", "warum", "wieso",
            "welche", "welcher", "welches", "welchen", "wieviel",
            "brauche", "mochte", "moechte", "konnen", "koennen", "kann", "konnte", "koennte", "wuerde", "wurde",
            "haben", "habe", "funktioniert", "kosten", "kostet", "preis", "preise",
            "tage", "tagen", "woche", "wochen", "monat", "monate", "monaten", "stunde", "stunden",
            "daten", "datenvolumen", "unbegrenzt", "unbegrenzte", "unbegrenztes",
            "guenstig", "gunstig", "guenstige", "gunstige", "guenstiger", "gunstiger", "billig", "billiger",
            "tarife", "tarifen", "paket", "pakete", "paketen", "reise", "reisen",
            "laender", "lander", "optionen", "auswaehlen", "auswahlen", "waehlen", "wahlen",
            "kaufen", "bestellen", "buchen", "installieren", "aktivieren", "aktivierung", "einrichten",
            "einstellungen", "verbindungen", "mobilfunk", "mobilfunknetz", "mobilfunknetze",
            "datenroaming", "flugmodus", "hinzufuegen", "hinzufugen", "scannen", "anzeigen",
            "hilfe", "helfen", "netz", "empfang", "geraet", "gerat", "telefon", "kompatibel",
            "abdeckung", "netzabdeckung", "rueckerstattung", "ruckerstattung", "erstattung",
            "gueltigkeit", "gultigkeit", "laufzeit", "verbleibend", "restguthaben", "teilen", "aufladen",
            "gute", "besser", "beste", "besten", "empfehlen", "empfehlung",
            "unterstuetzung", "unterstutzung", "kundendienst", "anleitung", "schritte", "karte", "simkarte",
            "leitung", "nummer", "hinweis", "fehler", "antwort", "antworten",
            "erklaeren", "erklaren", "schreiben", "sprechen", "wechseln", "weiter",
            "deutsch", "deutsche", "deutschen", "deutschland", "oesterreich", "osterreich", "schweiz",
            "suedkorea", "sudkorea", "frankreich", "spanien", "italien", "grossbritannien"
    );

    private static final Set<String> GREETINGS = Set.of(
            "hallo", "guten morgen", "guten tag", "guten abend",
            "servus", "gruss gott", "gruess gott", "gruezi", "grueezi"
    );

    private static final Set<String> NEUTRAL_WORDS = Set.of(
            "ja", "nein", "ok", "okay", "danke", "vielen dank", "einverstanden", "alles klar", "stimmt", "genau",
            "deutschland", "osterreich", "oesterreich", "schweiz", "japan", "korea", "sudkorea", "suedkorea",
            "vietnam", "china", "thailand", "taiwan", "singapur", "malaysia", "indonesien", "australien",
            "europa", "asien", "frankreich", "italien", "spanien", "portugal",
            "vereinigtes konigreich", "vereinigtes koenigreich", "grossbritannien",
            "vereinigte staaten", "usa", "kanada", "mexiko", "brasilien",
            "hongkong", "hong kong", "macau", "turkei", "tuerkei",
            "tokio", "seoul", "bangkok", "paris", "london", "berlin",
            "munchen", "muenchen", "frankfurt", "wien", "zurich", "zuerich"
    );

    private static final Pattern NEUTRAL_QUANTITY = Pattern.compile(
            "\\d+(?:[.,]\\d+)?\\s*(?:tage?n?|wochen?|monate?n?|stunden?|gb|mb|tb|gigabytes?|megabytes?|eur|usd|chf|euros?|dollars?|franken|sfr\\.?)"
    );

    private static final Pattern VIETNAMESE_CHARS = Pattern.compile("[ăđươĂĐƯƠ\\u1EA0-\\u1EF9]");
    private static final Pattern GERMAN_UMLAUT_AO = Pattern.compile("[äöÄÖ]");
    private static final Pattern GERMAN_UMLAUT_U = Pattern.compile("(?<![gq])ü|ü(?![ei])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern NEGATED_COMMAND = Pattern.compile(
            "(?:^| )(?:nicht|kein|keine|keinen|nie|niemals|ohne|statt|anstatt|not|don t|dont|do not|never|khong|dung|pas|no|non|nao|sem|nunca|sin)(?: |$)"
    );

    private static final Pattern NEGATED_GERMAN_MENTION = Pattern.compile(
            "(?:^| )(?:nicht|kein|keine|keinen|nie|niemals|ohne|statt|anstatt) (?:.* )?(?:auf |in |ins |zu )?(?:deutsch|deutsche|german|allemand|aleman|alemao|tieng duc)\\b"
                    + "|(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas|no|non|nao|sem|nunca|sin)\\b.*\\b(?:deutsch|deutsche|german|allemand|aleman|alemao|tieng duc)\\b"
                    + "|^(?:nicht|kein|keine|keinen|nie|niemals|ohne|statt|anstatt) "
    );

    private static final String TARGET_LANGUAGES =
            "(deutsch|englisch|vietnamesisch|vereinfachtes chinesisch|traditionelles chinesisch|chinesisch"
                    + "|koreanisch|japanisch|franzosisch|franzoesisch|spanisch|portugiesisch|italienisch"
                    + "|russisch|thailandisch|thailaendisch|hindi|laotisch|khmer|kambodschanisch|arabisch)";

    private static final String TARGET_LANGUAGES_WITH_THAI =
            "(deutsch|englisch|vietnamesisch|vereinfachtes chinesisch|traditionelles chinesisch|chinesisch"
                    + "|koreanisch|japanisch|franzosisch|franzoesisch|spanisch|portugiesisch|italienisch"
                    + "|russisch|thailandisch|thailaendisch|thai|hindi|laotisch|khmer|kambodschanisch|arabisch)";

    private static final String MODAL_PREFIX =
            "(?:(?:bitte )?(?:(?:kannst|konntest|koenntest|willst|mochtest|moechtest) du "
                    + "|(?:konnen|koennen|konnten|koennten|wurden|wuerden|mochten|moechten) sie )?(?:(?:mir|uns) )?(?:bitte )?(?:(?:es|das) )?)?";

    private static final String VERB_FIRST =
            "(?:antworte|antworten(?: sie)?|beantworte|beantworten(?: sie)?|sprich|sprechen(?: sie)?|rede|reden(?: sie)?"
                    + "|erklare|erklaere|erklaren(?: sie)?|erklaeren(?: sie)?|schreib|schreibe|schreiben(?: sie)?"
                    + "|wechsel|wechsle|wechseln(?: sie)?|fahre|fahren(?: sie)?|mach|mache|machen(?: sie)?"
                    + "|nutze|nutzen(?: sie)?|verwende|verwenden(?: sie)?)";

    private static final String VERB_INFINITIVES =
            "(?:antwort(?:e|en)|beantwort(?:e|en)|sprech(?:e|en)|red(?:e|en)"
                    + "|erklar(?:e|en)|erklaer(?:e|en)|schreib(?:e|en)|wechseln|fortfahren|weitermachen|nutzen|verwenden)";

    private static final String POLITE_SUFFIX = "(?: (?:bitte|danke|vielen dank))?";

    private static final Pattern GERMAN_COMMAND_ONLY = Pattern.compile(
            "^(?:" + MODAL_PREFIX + VERB_FIRST + "(?: (?:mir|uns|es|das))?(?: bitte)?(?: (?:auf|in|ins|zu|zur|zum|mit))? " + TARGET_LANGUAGES_WITH_THAI + "(?: (?:fort|weiter))?"
                    + "|" + MODAL_PREFIX + "(?:(?:auf|in|ins|zu|zur|zum|mit) )?" + TARGET_LANGUAGES_WITH_THAI + " " + VERB_INFINITIVES
                    + "|(?:bitte )?(?:auf|in|ins|zu|zur|zum) " + TARGET_LANGUAGES_WITH_THAI
                    + "|(?:bitte )?" + TARGET_LANGUAGES
                    + "|thai bitte)" + POLITE_SUFFIX + "$"
    );

    private static final Pattern GERMAN_COMMAND_PREFIX = Pattern.compile(
            "^(?:" + MODAL_PREFIX + VERB_FIRST + "(?: (?:mir|uns|es|das))?(?: bitte)?(?: (?:auf|in|ins|zu|zur|zum|mit))? " + TARGET_LANGUAGES_WITH_THAI + "(?: (?:fort|weiter))?\\b"
                    + "|" + MODAL_PREFIX + "(?:(?:auf|in|ins|zu|zur|zum|mit) )?" + TARGET_LANGUAGES_WITH_THAI + " " + VERB_INFINITIVES + "\\b"
                    + "|(?:bitte )?(?:auf|in) deutsch(?: bitte)?\\b"
                    + "|deutsch bitte\\b)"
    );

    private static final Pattern FOREIGN_TO_GERMAN_ONLY = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? german(?: (?:please|thanks))?$"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng duc(?: (?:please|nhe|nha|giup minh))?$"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|a l) allemand(?: (?:s il vous plait|svp|merci))?$"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|responder|contesta|conteste|contestar|habla|hable|hablar|explica|explique|explicar|escribe|escriba|escribir|continua|continue|continuar|cambia|cambie|cambiar)(?: (?:en|a|al))? aleman(?: (?:por favor|gracias))?$"
                    + "|^(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?(?:responde|responda|responder|fala|fale|falar|explica|explique|explicar|escreve|escreva|escrever|continua|continue|continuar|muda|mude|mudar|troca|troque|trocar)(?: (?:em|para|a))? alemao(?: (?:por favor|obrigado|obrigada))?$"
                    + "|^(?:german(?: please| thanks)?|tieng duc(?: (?:please|nhe|nha|giup minh))?|(?:en )?allemand(?: (?:s il vous plait|svp|merci))?|(?:(?:por favor )?en )?aleman(?: por favor)?|(?:(?:por favor )?em )?alemao(?: por favor)?)$"
    );

    private static final Pattern FOREIGN_TO_GERMAN_PREFIX = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? german\\b"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng duc\\b"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|a l) allemand\\b"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|responder|contesta|conteste|contestar|habla|hable|hablar|explica|explique|explicar|escribe|escriba|escribir|continua|continue|continuar|cambia|cambie|cambiar)(?: (?:en|a|al))? aleman\\b"
                    + "|^(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?(?:responde|responda|responder|fala|fale|falar|explica|explique|explicar|escreve|escreva|escrever|continua|continue|continuar|muda|mude|mudar|troca|troque|trocar)(?: (?:em|para|a))? alemao\\b"
                    + "|^(?:en )?allemand\\b"
                    + "|^(?:por favor )?en aleman\\b"
                    + "|^(?:por favor )?em alemao\\b"
    );

    private GermanLanguage() { }

    public static boolean hasVietnameseCharacters(String text) {
        if (text == null || text.isBlank()) return false;
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        return VIETNAMESE_CHARS.matcher(nfc).find();
    }

    public static boolean hasOrthographicCue(String text) {
        if (text == null || text.isBlank()) return false;
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        if (VIETNAMESE_CHARS.matcher(nfc).find()) {
            return false;
        }
        if (nfc.indexOf('ß') >= 0 || nfc.indexOf('ẞ') >= 0) {
            return true;
        }
        return GERMAN_UMLAUT_AO.matcher(nfc).find() || GERMAN_UMLAUT_U.matcher(nfc).find();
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
        if (NEGATED_COMMAND.matcher(normalized).find() || NEGATED_GERMAN_MENTION.matcher(trimmed).find()) {
            return null;
        }
        if (FOREIGN_TO_GERMAN_ONLY.matcher(normalized).matches()) {
            return "de-DE";
        }
        var match = GERMAN_COMMAND_ONLY.matcher(normalized);
        if (match.matches()) {
            for (int group = 1; group <= match.groupCount(); group++) {
                String target = match.group(group);
                if (target != null) return mapTarget(target);
            }
            return "de-DE";
        }
        return null;
    }

    public static String requestedLanguage(String clause, String command) {
        if (clause == null || command == null || command.isBlank()) return null;
        String trimmed = Normalizer.normalize(clause, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (NEGATED_GERMAN_MENTION.matcher(command).find() || NEGATED_GERMAN_MENTION.matcher(trimmed).find()) {
            return null;
        }
        String exact = request(clause, command);
        if (exact != null) return exact;
        if (NEGATED_COMMAND.matcher(command).find()) {
            return null;
        }
        if (FOREIGN_TO_GERMAN_PREFIX.matcher(command).lookingAt()) {
            return "de-DE";
        }
        var match = GERMAN_COMMAND_PREFIX.matcher(command);
        if (match.lookingAt()) {
            for (int group = 1; group <= match.groupCount(); group++) {
                String target = match.group(group);
                if (target != null) return mapTarget(target);
            }
            return "de-DE";
        }
        return null;
    }

    private static String mapTarget(String target) {
        if (target == null) return null;
        return switch (target) {
            case "deutsch" -> "de-DE";
            case "englisch" -> "en";
            case "vietnamesisch" -> "vi";
            case "chinesisch", "vereinfachtes chinesisch" -> "zh-CN";
            case "traditionelles chinesisch" -> "zh-TW";
            case "koreanisch" -> "ko-KR";
            case "japanisch" -> "ja-JP";
            case "franzosisch", "franzoesisch" -> "fr-FR";
            case "spanisch" -> "es-ES";
            case "portugiesisch" -> "pt-PT";
            case "italienisch" -> "it-IT";
            case "russisch" -> "ru-RU";
            case "thailandisch", "thailaendisch", "thai" -> "th-TH";
            case "hindi" -> "hi-IN";
            case "laotisch" -> "lo-LA";
            case "khmer", "kambodschanisch" -> "km-KH";
            case "arabisch" -> "ar-SA";
            default -> null;
        };
    }
}
