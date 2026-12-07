package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Spanish (es-ES) lexical cues, neutral slot rules, and explicit language switch helpers. */
public final class SpanishLanguage {
    // Distinctive Spanish cues; ambiguous tokens (plan, no, a, en, de, ok, esim, sim, gb, mb, roaming, wifi) are excluded.
    public static final Set<String> WORDS = Set.of(
            "hola", "buenos", "buenas", "dias", "tardes", "noches", "gracias", "favor",
            "necesito", "necesita", "necesitas", "quiero", "quiere", "quieres",
            "viaje", "viajar", "viajo", "dia", "semana", "semanas", "mes", "meses",
            "datos", "ilimitado", "ilimitada", "ilimitados", "ilimitadas",
            "precio", "precios", "presupuesto", "instalar", "activar", "configuracion", "configurar",
            "ajustes", "itinerancia", "ayuda", "ayudar", "recomienda", "recomiendas",
            "mejor", "mejores", "barato", "barata", "baratos", "baratas",
            "paquete", "paquetes", "planes", "tarifa", "tarifas",
            "cuanto", "cuantos", "cuanta", "cuantas", "cuesta", "cuestan",
            "como", "donde", "cuando", "cual", "cuales", "para",
            "tengo", "tienes", "tiene", "puede", "puedes", "puedo", "disponible", "disponibles",
            "movil", "moviles", "telefono", "dispositivo", "cobertura", "reembolso", "senal",
            "funciona", "conexion", "espanol", "castellano", "comprar", "compro",
            "elegir", "opcion", "opciones", "escanear", "anadir", "codigo",
            "avion", "linea", "redes", "tarjeta", "problema", "soporte", "atencion",
            "despues", "antes", "llegar", "duracion", "validez", "restante", "compartir"
    );

    private static final Set<String> GREETINGS = Set.of(
            "hola", "buenos dias", "buenas tardes", "buenas noches", "que tal", "buenas"
    );

    private static final Set<String> NEUTRAL_WORDS = Set.of(
            "si", "no", "vale", "gracias", "de acuerdo", "ok", "okay",
            "japon", "corea", "corea del sur", "vietnam", "china", "tailandia", "taiwan",
            "singapur", "malasia", "indonesia", "australia", "europa", "asia",
            "francia", "alemania", "italia", "reino unido", "estados unidos", "eeuu",
            "espana", "mexico", "canada", "hong kong", "macao", "turquia",
            "tokio", "seul", "bangkok", "paris", "londres", "madrid", "barcelona"
    );

    private static final Pattern NEUTRAL_QUANTITY = Pattern.compile(
            "\\d+(?:[.,]\\d+)?\\s*(?:dias?|semanas?|mes(?:es)?|horas?|gb|mb|tb|gigas?|megas?|eur|usd|mxn|euros?|dolares?)"
    );

    private static final Pattern NEGATED_COMMAND = Pattern.compile(
            "(?:^| )(?:no(?: quiero| uses| hables| respondas| contestes| escribas| cambies| en| con| por)?|sin|nunca|not|don t|dont|do not|never|khong|dung|pas)(?: |$)"
    );

    private static final Pattern NEGATED_SPANISH_MENTION = Pattern.compile(
            "(?:^| )(?:no (?:me |quiero |uses |hables |respondas |contestes |escribas |cambies |necesito )?(?:responder |hablar |contestar )?(?:en |con |por )?(?:espanol|castellano|spanish)"
                    + "|(?:sin|nunca|not|don t|dont|do not|never|khong|dung|pas) (?:en |in |bang )?(?:espanol|castellano|spanish|tieng tay ban nha)"
                    + "|(?:not|don t|dont|do not|never|khong|dung|pas)\\b.*\\b(?:espanol|castellano|spanish|tieng tay ban nha)"
                    + "|^(?:no|nunca|sin) )"
    );

    private static final Set<String> PORTUGUESE_SHARED_WORDS = Set.of(
            "dia", "dias", "semana", "semanas", "mes", "meses", "tardes", "favor", "viajar",
            "ilimitado", "ilimitada", "ilimitados", "ilimitadas", "instalar", "configurar",
            "barato", "barata", "baratos", "baratas", "como", "para", "tarifa", "tarifas",
            "cobertura", "reembolso", "funciona", "comprar", "compro", "redes", "problema",
            "antes", "codigo", "compartir", "escanear"
    );

    private static final String TARGET_LANGUAGES =
            "(espanol|castellano|ingles|vietnamita|chino simplificado|chino tradicional|chino|coreano|japones|frances|ruso|tailandes|portugues|aleman|italiano|hindi|hindu|lao|laosiano|jemer|camboyano|arabe)";

    private static final String SPANISH_VERBS =
            "(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?"
                    + "(?:responde|responda|responded|respondeme|responder|responderme"
                    + "|contesta|conteste|contestame|contestar|contestarme"
                    + "|habla|hable|hablame|hablar|hablarme"
                    + "|explica|explique|explicame|explicar|explicarme"
                    + "|escribe|escriba|escribeme|escribir|escribirme"
                    + "|continua|continue|continuar|sigue|siga|seguir"
                    + "|cambia|cambie|cambiar|pasate|pasa|pasar|usa|use|usar|utiliza|utilice|utilizar)";

    private static final String POLITE_SUFFIX = "(?: (?:por favor|porfa|gracias))?";

    private static final Pattern SPANISH_COMMAND_ONLY = Pattern.compile(
            "^(?:" + SPANISH_VERBS + "(?: (?:en|a|al))? " + TARGET_LANGUAGES
                    + "|(?:por favor )?(?:en )?" + TARGET_LANGUAGES + ")" + POLITE_SUFFIX + "$"
    );

    private static final Pattern SPANISH_COMMAND_PREFIX = Pattern.compile(
            "^(?:" + SPANISH_VERBS + "(?: (?:en|a|al))? " + TARGET_LANGUAGES
                    + "|(?:por favor )?en (?:espanol|castellano))\\b"
    );

    private static final Pattern FOREIGN_TO_SPANISH_ONLY = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? (?:spanish|castilian)(?: (?:please|thanks))?$"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng tay ban nha(?: (?:please|nhe|nha|giup minh))?$"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|au) espagnol(?: (?:s il vous plait|svp|merci))?$"
                    + "|^(?:spanish(?: please| thanks)?|tieng tay ban nha(?: (?:please|nhe|nha|giup minh))?)$"
    );

    private static final Pattern FOREIGN_TO_SPANISH_PREFIX = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? (?:spanish|castilian)\\b"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng tay ban nha\\b"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|au) espagnol\\b"
    );

    private SpanishLanguage() { }

    public static boolean hasOrthographicCue(String text) {
        return text != null && (text.indexOf('ñ') >= 0 || text.indexOf('Ñ') >= 0
                || text.indexOf('¿') >= 0 || text.indexOf('¡') >= 0);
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

    public static long countDistinctCues(Set<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return 0;
        return tokens.stream().filter(token -> WORDS.contains(token) && !PORTUGUESE_SHARED_WORDS.contains(token)).count();
    }

    public static String request(String raw, String normalized) {
        if (raw == null || normalized == null || normalized.isBlank()) return null;
        String trimmed = Normalizer.normalize(raw, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (NEGATED_COMMAND.matcher(normalized).find() || NEGATED_SPANISH_MENTION.matcher(trimmed).find()) {
            return null;
        }
        if (FOREIGN_TO_SPANISH_ONLY.matcher(normalized).matches()) {
            return "es-ES";
        }
        var match = SPANISH_COMMAND_ONLY.matcher(normalized);
        if (match.matches()) {
            String target = match.group(1) != null ? match.group(1) : match.group(2);
            return mapTarget(target);
        }
        return null;
    }

    public static String requestedLanguage(String clause, String command) {
        if (clause == null || command == null || command.isBlank()) return null;
        String trimmed = Normalizer.normalize(clause, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (NEGATED_SPANISH_MENTION.matcher(command).find() || NEGATED_SPANISH_MENTION.matcher(trimmed).find()) {
            return null;
        }
        String exact = request(clause, command);
        if (exact != null) return exact;
        if (FOREIGN_TO_SPANISH_PREFIX.matcher(command).lookingAt()) {
            return "es-ES";
        }
        var match = SPANISH_COMMAND_PREFIX.matcher(command);
        if (match.lookingAt()) {
            String target = match.group(1);
            return target == null ? "es-ES" : mapTarget(target);
        }
        return null;
    }

    private static String mapTarget(String target) {
        if (target == null) return null;
        return switch (target) {
            case "espanol", "castellano" -> "es-ES";
            case "ingles" -> "en";
            case "vietnamita" -> "vi";
            case "chino", "chino simplificado" -> "zh-CN";
            case "chino tradicional" -> "zh-TW";
            case "coreano" -> "ko-KR";
            case "japones" -> "ja-JP";
            case "frances" -> "fr-FR";
            case "ruso" -> "ru-RU";
            case "tailandes" -> "th-TH";
            case "portugues" -> "pt-PT";
            case "aleman" -> "de-DE";
            case "italiano" -> "it-IT";
            case "hindi", "hindu" -> "hi-IN";
            case "lao", "laosiano" -> "lo-LA";
            case "jemer", "camboyano" -> "km-KH";
            case "arabe" -> "ar-SA";
            default -> null;
        };
    }
}
