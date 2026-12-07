package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Portuguese (pt-PT) lexical cues, neutral slot rules, and explicit language switch helpers. */
public final class PortugueseLanguage {
    // Strictly Portuguese-distinctive cues; ES/PT-identical tokens (dias, semanas, meses, barato, para, viajar,
    // comprar, funciona, ilimitado, instalar, configurar, favor, como, tarifa, cobertura, reembolso, problema,
    // antes, codigo, redes, plan, escanear) are excluded.
    public static final Set<String> WORDS = Set.of(
            "ola", "oi", "bom", "boa", "noite", "obrigado", "obrigada",
            "preciso", "precisa", "precisamos", "quero", "quer", "queremos",
            "viagem", "dados", "moveis", "movel", "telemovel", "celular", "aparelho",
            "preco", "precos", "orcamento", "ativar", "ativacao", "definicoes", "configuracoes",
            "ajuda", "ajudar", "recomenda", "recomendar", "melhor", "melhores",
            "pacote", "pacotes", "plano", "planos", "quanto", "quantos", "quantas", "custa", "custam",
            "onde", "quando", "qual", "quais", "tenho", "tem", "temos",
            "pode", "posso", "podemos", "disponivel", "disponiveis", "sinal", "conexao", "ligacao",
            "portugues", "portuguesa", "escolher", "opcao", "opcoes", "digitalizar", "adicionar",
            "aviao", "linha", "cartao", "suporte", "atendimento", "depois", "chegar",
            "duracao", "validade", "restante", "partilhar", "compartilhar", "recarregar",
            "nao", "sao", "voce", "voces", "com", "sem", "tambem", "entao",
            "um", "uma", "uns", "umas", "meu", "minha", "seu", "sua", "nosso", "nossa",
            "estou", "estamos", "tudo", "bem", "aqui", "isso", "sim", "correto", "certo",
            "vietna", "vietname", "japao", "coreia", "tailandia", "alemanha", "franca", "espanha", "suica"
    );

    private static final Set<String> GREETINGS = Set.of(
            "ola", "oi", "bom dia", "boa tarde", "boa noite", "tudo bem"
    );

    private static final Set<String> NEUTRAL_WORDS = Set.of(
            "sim", "nao", "ok", "okay", "obrigado", "obrigada", "de acordo",
            "japao", "coreia", "coreia do sul", "vietna", "vietname", "china", "tailandia", "taiwan",
            "singapura", "cingapura", "malasia", "indonesia", "australia", "europa", "asia",
            "franca", "alemanha", "italia", "reino unido", "estados unidos", "eua",
            "espanha", "portugal", "brasil", "suica", "mexico", "canada", "hong kong", "macau", "turquia",
            "toquio", "seul", "banguecoque", "bangkok", "paris", "londres", "lisboa", "porto",
            "madrid", "sao paulo", "rio de janeiro"
    );

    private static final Pattern NEUTRAL_QUANTITY = Pattern.compile(
            "\\d+(?:[.,]\\d+)?\\s*(?:dias?|semanas?|m[eê]s(?:es)?|horas?|gb|mb|tb|gigas?|megas?|eur|usd|brl|euros?|d[oó]lares?|reais?)"
    );

    private static final Pattern VIETNAMESE_CHARS = Pattern.compile("[ăđươĂĐƯƠ\\u1EA0-\\u1EF9]");

    private static final Pattern PT_CEDILLA_CUE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:\\p{L}+(?:ção|ções|ça|ças|ço|ços)|preço|preços|orçamento|orçamentos|opção|opções"
                    + "|configuração|configurações|definição|definições|ligação|ligações|conexão|conexões"
                    + "|ativação|ativações|duração|durações|frança|suíça)(?![\\p{L}\\p{N}])"
    );

    private static final Pattern PT_TILDE_CUE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:\\p{L}*(?:ão|ões|ãe|ães)|não|são|então|avião|cartão|japão|vietnã|alemão|alemã|amanhã|maçã)(?![\\p{L}\\p{N}])"
    );

    private static final Pattern NEGATED_COMMAND = Pattern.compile(
            "(?:^| )(?:nao(?: quero| uses| use| fales| fale| respondas| responda| escrevas| escreva| mudes| mude| em| com| por)?|sem|nunca|not|don t|dont|do not|never|khong|dung|pas|no)(?: |$)"
    );

    private static final Pattern NEGATED_PORTUGUESE_MENTION = Pattern.compile(
            "(?:^| )(?:nao (?:me |quero |uses |use |fales |fale |respondas |responda |escrevas |escreva |mudes |mude |preciso )?(?:responder |falar |escrever )?(?:em |com |por )?(?:portugues|portuguesa|portuguese)"
                    + "|(?:sem|nunca|not|don t|dont|do not|never|khong|dung|pas|no|sin) (?:em |in |bang |en )?(?:portugues|portuguesa|portuguese|portugais|tieng bo dao nha)"
                    + "|(?:not|don t|dont|do not|never|khong|dung|pas|no)\\b.*\\b(?:portugues|portuguesa|portuguese|portugais|tieng bo dao nha)"
                    + "|^(?:nao|nunca|sem) )"
    );

    private static final String TARGET_LANGUAGES =
            "(portugues|ingles|vietnamita|chines simplificado|chines tradicional|chines|coreano|japones|frances|russo|tailandes|espanhol|castelhano|alemao|italiano|hindi|lao|laosiano|khmer|cambojano|arabe)";

    private static final String PORTUGUESE_VERBS =
            "(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?"
                    + "(?:responde|responda|respondam|responde me|responder|responder me"
                    + "|fala|fale|falam|fala me|falar|falar me"
                    + "|explica|explique|explica me|explicar|explicar me"
                    + "|escreve|escreva|escreve me|escrever|escrever me"
                    + "|continua|continue|continuar|segue|siga|seguir"
                    + "|muda|mude|mudar|troca|troque|trocar|usa|use|usar|utiliza|utilize|utilizar)";

    private static final String POLITE_SUFFIX = "(?: (?:por favor|obrigado|obrigada|por obsequio))?";

    private static final Pattern PORTUGUESE_COMMAND_ONLY = Pattern.compile(
            "^(?:" + PORTUGUESE_VERBS + "(?: (?:em|para|a))? " + TARGET_LANGUAGES
                    + "|(?:por favor )?(?:em )?" + TARGET_LANGUAGES + ")" + POLITE_SUFFIX + "$"
    );

    private static final Pattern PORTUGUESE_COMMAND_PREFIX = Pattern.compile(
            "^(?:" + PORTUGUESE_VERBS + "(?: (?:em|para|a))? " + TARGET_LANGUAGES
                    + "|(?:por favor )?em portugues)\\b"
    );

    private static final Pattern FOREIGN_TO_PORTUGUESE_ONLY = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? portuguese(?: (?:please|thanks))?$"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng bo dao nha(?: (?:please|nhe|nha|giup minh))?$"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|au) portugais(?: (?:s il vous plait|svp|merci))?$"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|responder|contesta|conteste|contestar|habla|hable|hablar|explica|explique|explicar|escribe|escriba|escribir|continua|continue|continuar|cambia|cambie|cambiar)(?: (?:en|a|al))? portugues(?: (?:por favor|gracias))?$"
                    + "|^(?:portuguese(?: please| thanks)?|tieng bo dao nha(?: (?:please|nhe|nha|giup minh))?|(?:por favor )?en portugues(?: por favor)?|(?:en )?portugais(?: (?:s il vous plait|svp|merci))?)$"
    );

    private static final Pattern FOREIGN_TO_PORTUGUESE_PREFIX = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? portuguese\\b"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng bo dao nha\\b"
                    + "|^(?:(?:pouvez vous|pourriez vous|merci de) )?(?:reponds|repondez|repondre|parle|parlez|parler|ecris|ecrivez|ecrire|continue|continuez|continuer|explique|expliquez|expliquer|passez) (?:en|au) portugais\\b"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|responder|contesta|conteste|contestar|habla|hable|hablar|explica|explique|explicar|escribe|escriba|escribir|continua|continue|continuar|cambia|cambie|cambiar)(?: (?:en|a|al))? portugues\\b"
                    + "|^(?:por favor )?en portugues\\b"
                    + "|^(?:en )?portugais\\b"
    );

    private PortugueseLanguage() { }

    public static boolean hasVietnameseCharacters(String text) {
        if (text == null || text.isBlank()) return false;
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        return VIETNAMESE_CHARS.matcher(nfc).find();
    }

    public static boolean hasPortugueseOrthographicCue(String text) {
        if (text == null || text.isBlank()) return false;
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        if (VIETNAMESE_CHARS.matcher(nfc).find()) {
            return false;
        }
        String lower = nfc.toLowerCase(Locale.ROOT);
        return PT_CEDILLA_CUE.matcher(lower).find() || PT_TILDE_CUE.matcher(lower).find();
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
        if (NEGATED_COMMAND.matcher(normalized).find() || NEGATED_PORTUGUESE_MENTION.matcher(trimmed).find()) {
            return null;
        }
        if (FOREIGN_TO_PORTUGUESE_ONLY.matcher(normalized).matches()) {
            return "pt-PT";
        }
        var match = PORTUGUESE_COMMAND_ONLY.matcher(normalized);
        if (match.matches()) {
            String target = match.group(1) != null ? match.group(1) : match.group(2);
            return mapTarget(target);
        }
        return null;
    }

    public static String requestedLanguage(String clause, String command) {
        if (clause == null || command == null || command.isBlank()) return null;
        String trimmed = Normalizer.normalize(clause, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        if (NEGATED_PORTUGUESE_MENTION.matcher(command).find() || NEGATED_PORTUGUESE_MENTION.matcher(trimmed).find()) {
            return null;
        }
        String exact = request(clause, command);
        if (exact != null) return exact;
        if (FOREIGN_TO_PORTUGUESE_PREFIX.matcher(command).lookingAt()) {
            return "pt-PT";
        }
        var match = PORTUGUESE_COMMAND_PREFIX.matcher(command);
        if (match.lookingAt()) {
            String target = match.group(1);
            return target == null ? "pt-PT" : mapTarget(target);
        }
        return null;
    }

    private static String mapTarget(String target) {
        if (target == null) return null;
        return switch (target) {
            case "portugues" -> "pt-PT";
            case "ingles" -> "en";
            case "vietnamita" -> "vi";
            case "chines", "chines simplificado" -> "zh-CN";
            case "chines tradicional" -> "zh-TW";
            case "coreano" -> "ko-KR";
            case "japones" -> "ja-JP";
            case "frances" -> "fr-FR";
            case "russo" -> "ru-RU";
            case "tailandes" -> "th-TH";
            case "espanhol", "castelhano" -> "es-ES";
            case "alemao" -> "de-DE";
            case "italiano" -> "it-IT";
            case "hindi" -> "hi-IN";
            case "lao", "laosiano" -> "lo-LA";
            case "khmer", "cambojano" -> "km-KH";
            case "arabe" -> "ar-SA";
            default -> null;
        };
    }
}
