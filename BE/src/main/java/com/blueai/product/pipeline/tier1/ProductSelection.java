package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/** A choice points to an earlier displayed SKU, never to an earlier price or mutable result order. */
public final class ProductSelection {
    private ProductSelection() { }

    public enum Preference { NONE, CHEAPEST, HIGHEST_DATA, HIGHEST_PRICE }

    public record PriceChoice(BigDecimal amount, String currency) {
        public boolean matches(ProductFacts fact) {
            return amount != null && currency.equals(fact.currencyCode()) && fact.sellingPrice() != null
                    && amount.compareTo(fact.sellingPrice()) == 0;
        }
    }

    private static final Pattern RUSSIAN_CHOICE = Pattern.compile(
            "^(?:(?:да|хорошо|тогда|пожалуйста)[,]?\\h+)*(?:я\\h+)?"
                    + "(?:беру|возьму|выбираю|выберу|заказываю|закажу|куплю|оформлю|закажите|оформите"
                    + "|хочу\\h+(?:взять|выбрать|купить|заказать|оформить)"
                    + "|давайте\\h+(?:купим|закажем|оформим))(?!\\p{L})");
    private static final Pattern RUSSIAN_PRICE_CHOICE = Pattern.compile(
            "(?<!\\p{L})за\\h+(?=[\\d$€¥]|(?:vnd|usd|eur|gbp|cny|jpy|krw)\\h)(.*)$");
    private static final Pattern RUSSIAN_HIGHEST_PRICE = Pattern.compile(
            "(?<!\\p{L})сам(?:ый|ая|ое|ую)\\h+дорог(?:ой|ая|ое|ую)(?!\\p{L})|самая\\h+высокая\\h+цена");
    private static final Pattern RUSSIAN_CHEAPEST = Pattern.compile(
            "(?<!\\p{L})сам(?:ый|ая|ое|ую)\\h+д[её]ш[её]в(?:ый|ая|ое|ую)(?!\\p{L})|самая\\h+низкая\\h+цена");
    private static final Pattern RUSSIAN_HIGHEST_DATA = Pattern.compile(
            "(?<!\\p{L})(?:больше всего|максимум|самый большой объ[её]м|наибольший объ[её]м|с самым большим (?:объ[её]мом|трафиком|количеством))\\s*(?:данных|трафика|гигабайт(?:ов)?|гб|интернета)?(?!\\p{L})"
            + "|(?<!\\p{L})максимальн(?:ый|ым|ого)\\s*(?:трафик|объ[её]м(?:ом)?(?:\\s*(?:данных|трафика))?)(?!\\p{L})");
    private static final String RUSSIAN_ORDINAL_WORD =
            "перв(?:ый|ая|ое|ую)|втор(?:ой|ая|ое|ую)|трет(?:ий|ья|ье|ью)|четв[её]рт(?:ый|ая|ое|ую)|пят(?:ый|ая|ое|ую)|шест(?:ой|ая|ое|ую)";
    private static final String RUSSIAN_PLAN_WORD = "пакет|вариант|тариф|опци[яю]|предложени[ея]|e-?sim";
    private static final Pattern RUSSIAN_ORDINAL = Pattern.compile(
            "(?<!\\p{L})(" + RUSSIAN_ORDINAL_WORD + ")(?=\\h*[,.!?;]|\\h*$"
                    + "|\\h+(?:" + RUSSIAN_PLAN_WORD + "|из\\h+списка|за)(?!\\p{L}))"
                    + "|(?:пакет|вариант|тариф|опци[яю])\\h*(?:(?:no|№|номер|#)\\h*)?([1-6])(?!\\d|\\h*(?:дн|день|недел|месяц|гб|мб|тб|gb|mb|tb|vnd|usd|eur|gbp|cny|jpy|krw|руб|долл|евро|донг))");
    private static final Pattern RUSSIAN_UNCONFIRMED_CHOICE = Pattern.compile(
            "[?？]|(?<!\\p{L})(?:не|если|или|либо|и\\h+(?:" + RUSSIAN_ORDINAL_WORD + "))(?!\\p{L})");
    private static final Pattern RUSSIAN_POLITE_OPTION = Pattern.compile(
            "^(?:" + RUSSIAN_ORDINAL_WORD + ")\\h+(?:" + RUSSIAN_PLAN_WORD + "),?\\h+пожалуйста[.!]*$");


    private static final String SPANISH_ORDINAL_WORD =
            "primer(?:o|a)?|segund[oa]|tercer(?:o|a)?|cuart[oa]|quint[oa]|sext[oa]";
    private static final Pattern SPANISH_ORDINAL = Pattern.compile(
            "(?:\\b(?:el|la)\\s+)?\\b(" + SPANISH_ORDINAL_WORD + ")\\b(?:\\s+(?:paquete|plan|opcion|esim))?(?!\\s*(?:dia|dias|semana|semanas|mes|meses|gb|mb|tb|gigas?|megas?|eur|usd|mxn|vnd|euros?|dolares?)\\b)"
                    + "|\\b(?:paquete|plan|opcion)\\s*(?:numero|num\\.?|no\\.?|n\\.?|#)?\\s*([1-6])\\b(?!\\s*(?:dias?|semanas?|mes(?:es)?|gb|mb|tb|gigas?|megas?|eur|usd|mxn|vnd|euros?|dolares?)\\b)");
    private static final Pattern SPANISH_PRICE_CHOICE = Pattern.compile(
            "\\b(?:me\\s+quedo\\s+con|elijo|tomo|me\\s+llevo|compro|dame|quiero|pido)\\s+(?:el|la)\\s+(?:(?:paquete|plan|opcion|esim)\\s+)?(?:de|por)\\s+(?=[\\d$€¥]|(?:vnd|usd|eur|gbp|cny|jpy|krw|mxn)\\h)(.*)$");
    private static final Pattern SPANISH_REFUSAL = Pattern.compile(
            "\\bno\\s+(?:(?:me|te|le|lo|la|los|las|nos)\\s+)*(?:quiero|quisiera|elijo|selecciono|escojo|tomo|llevo|quedo|compro|pido|ordeno|confirmo|voy\\s+a\\s+(?:comprar|pedir|tomar|elegir|confirmar))\\b"
                    + "|\\bno\\s+(?:deseo|necesito)\\s+(?:comprar|pedir|elegir|tomar|confirmar)\\b");
    private static final Pattern SPANISH_QUESTION = Pattern.compile(
            "(?:^¿|\\b(?:puedo|podria|se\\s+puede|cual|que|cuanto)\\b).*\\?$");
    private static final Pattern SPANISH_UNCONFIRMED_CHOICE = Pattern.compile(
            "\\b(?:el|la|un|una|paquete|plan|opcion|" + SPANISH_ORDINAL_WORD + "|barat[oa]|car[oa])\\b.{0,20}\\bo\\b.*\\b(?:" + SPANISH_ORDINAL_WORD + "|paquete|plan|opcion|barat[oa]|car[oa])\\b"
                    + "|\\bo\\s+(?:el|la)\\s+(?:" + SPANISH_ORDINAL_WORD + "|paquete|plan|opcion|mas\\s+(?:barat[oa]|car[oa]))\\b"
                    + "|\\bsi\\b.*\\b(?:" + SPANISH_ORDINAL_WORD + "|paquete|plan|opcion|barat[oa]|car[oa])\\b"
                    + "|\\b(?:" + SPANISH_ORDINAL_WORD + ")\\b.*\\b(?:y|o)\\s+(?:el|la)\\s+(?:" + SPANISH_ORDINAL_WORD + ")\\b");

    private static final String PORTUGUESE_ORDINAL_WORD =
            "primeir[oa]|segund[oa]|terceir[oa]|quart[oa]|quint[oa]|sext[oa]";
    private static final Pattern PORTUGUESE_ORDINAL = Pattern.compile(
            "(?:\\b(?:o|a)\\s+)?\\b(" + PORTUGUESE_ORDINAL_WORD + ")\\b(?:\\s+(?:pacote|plano|opcao|esim|e-?sim))?(?!\\s*(?:dias?|semanas?|mes(?:es)?|gb|mb|tb|gigas?|megas?|eur|usd|brl|mxn|vnd|euros?|dolares?|reais?)\\b)"
                    + "|\\b(?:pacote|plano|opcao)\\s*(?:numero|num\\.?|no\\.?|n\\.?|#)?\\s*([1-6])\\b(?!\\s*(?:dias?|semanas?|mes(?:es)?|gb|mb|tb|gigas?|megas?|eur|usd|brl|mxn|vnd|euros?|dolares?|reais?)\\b)");
    private static final Pattern PORTUGUESE_PRICE_CHOICE = Pattern.compile(
            "\\b(?:fico\\s+com|escolho|levo|compro|quero|peco|seleciono)\\s+(?:o|a)\\s+(?:(?:pacote|plano|opcao|esim)\\s+)?(?:de|por)\\s+(?=[\\d$€¥]|(?:vnd|usd|eur|brl|gbp|cny|jpy|krw|mxn|r\\$)\\h*)(.*)$");
    private static final Pattern PORTUGUESE_REFUSAL = Pattern.compile(
            "\\bnao\\s+(?:(?:me|te|lhe|o|a|os|as|nos)\\s+)*(?:quero|queria|gostaria|escolho|seleciono|levo|fico|compro|peco|encomendo|confirmo|vou\\s+(?:comprar|pedir|escolher|confirmar))\\b"
                    + "|\\bnao\\s+(?:desejo|preciso)\\s+(?:comprar|pedir|escolher|confirmar)\\b");
    private static final Pattern PORTUGUESE_QUESTION = Pattern.compile(
            "\\b(?:posso|poderia|da\\s+para|e\\s+possivel|qual|quais|que|quanto|quanta|quantos)\\b.*\\?$");
    private static final Pattern PORTUGUESE_UNCONFIRMED_CHOICE = Pattern.compile(
            "\\b(?:ou|se)\\b.*\\b(?:" + PORTUGUESE_ORDINAL_WORD + "|pacote|plano|opcao|barat[oa]|car[oa])\\b"
                    + "|\\b(?:" + PORTUGUESE_ORDINAL_WORD + ")\\b.*\\b(?:e|ou)\\s+(?:o|a)\\s+(?:" + PORTUGUESE_ORDINAL_WORD + ")\\b");

    private static final String GERMAN_ORDINAL_WORD =
            "erst(?:e|en|er|es)|zweit(?:e|en|er|es)|dritt(?:e|en|er|es)|viert(?:e|en|er|es)|f(?:u|ue)nft(?:e|en|er|es)|sechst(?:e|en|er|es)";
    private static final Pattern GERMAN_ORDINAL = Pattern.compile(
            "(?:\\b(?:d(?:er|ie|as|en|em))\\s+)?\\b(" + GERMAN_ORDINAL_WORD + ")\\b(?:\\s+(?:tarif|paket|option|angebot|esim|e-?sim))?(?!\\s*(?:tag(?:e|en)?|reisetag(?:e|en)?|woche(?:n)?|monat(?:e|en)?|gb|mb|tb|gigabytes?|megabytes?|eur|chf|usd|gbp|vnd|euros?|franken|dollars?|pfund)\\b)"
                    + "|\\b(?:tarif|paket|option|angebot)\\s*(?:nr\\.?|nummer|#)?\\s*([1-6])\\b(?!\\s*(?:tag(?:e|en)?|reisetag(?:e|en)?|woche(?:n)?|monat(?:e|en)?|gb|mb|tb|gigabytes?|megabytes?|eur|chf|usd|gbp|vnd|euros?|franken|dollars?|pfund)\\b)");
    private static final Pattern GERMAN_PRICE_CHOICE = Pattern.compile(
            "\\b(?:ich\\s+(?:nehme|wahle|w(?:a|ae)hle|bestelle|kaufe|mochte|will)|nehme|wahle|bestelle|kaufe)\\s+(?:den|die|das)\\s+(?:(?:tarif|paket|option|esim)\\s+)?(?:fur|fuer|zu|zum\\s+preis\\s+von|mit)\\s+(?=[\\d$€¥]|(?:vnd|usd|eur|chf|sfr|gbp|cny|jpy|krw|mxn|brl)\\h*)(.*)$");
    private static final Pattern GERMAN_REFUSAL = Pattern.compile(
            "\\b(?:(?:ich\\s+)?(?:nehme|wahle|bestelle|kaufe|will|mochte|brauche)\\s+.*\\b(?:nicht|kein(?:e|en|es)?)\\b|\\b(?:nicht|kein(?:e|en|es)?)\\s+(?:den|die|das|diesen|diese|dieses|dieser)?\\s*(?:tarif|paket|option|esim|bestellen|kaufen|nehmen|wahlen)\\b)");
    private static final Pattern GERMAN_QUESTION = Pattern.compile(
            "\\b(?:kann\\s+ich|konnte\\s+ich|darf\\s+ich|ist\\s+es\\s+moglich|welche[rns]?|was\\s+(?:ist|kostet)|wie\\s*viel)\\b.*\\?$");
    private static final Pattern GERMAN_UNCONFIRMED_CHOICE = Pattern.compile(
            "\\b(?:oder|wenn|falls)\\b.*\\b(?:" + GERMAN_ORDINAL_WORD + "|tarif|paket|option|gunstig\\p{L}*|billig\\p{L}*|teu\\p{L}*)\\b"
                    + "|\\b(?:" + GERMAN_ORDINAL_WORD + ")\\b.*\\b(?:und|oder)\\s+(?:d(?:er|ie|as|en)\\s+)?(?:" + GERMAN_ORDINAL_WORD + ")\\b");

    private static final String ITALIAN_ORDINAL_WORD =
            "prim[oa]|second[oa]|terz[oa]|quart[oa]|quint[oa]|sest[oa]";
    private static final Pattern ITALIAN_ORDINAL = Pattern.compile(
            "(?:\\b(?:il|la|lo|l['’])\\s*)?\\b(" + ITALIAN_ORDINAL_WORD + ")\\b(?:\\s+(?:piano|pacchetto|tariffa|opzione|offerta|esim|e-?sim))?(?!\\s*(?:giorn[oi]|settiman[ae]|mes[ei]|gb|mb|tb|giga(?:bytes?)?|mega(?:bytes?)?|eur|chf|usd|gbp|vnd|euros?|franchi|franco|dollar[io]|sterlin[ae])\\b)"
                    + "|\\b(?:piano|pacchetto|tariffa|opzione)\\s*(?:numero|num\\.?|n\\.?|#)?\\s*([1-6])\\b(?!\\s*(?:giorn[oi]|settiman[ae]|mes[ei]|gb|mb|tb|giga(?:bytes?)?|mega(?:bytes?)?|eur|chf|usd|gbp|vnd|euros?|franchi|franco|dollar[io]|sterlin[ae])\\b)");
    private static final Pattern ITALIAN_PRICE_CHOICE = Pattern.compile(
            "\\b(?:prendo|scelgo|compro|acquisto|ordino|voglio|vorrei|mi\\s+prendo|confermo)\\s+(?:(?:il|la|lo|l['’])\\s*(?:(?:piano|pacchetto|tariffa|opzione|esim)\\s+)?|quell[oa]\\s+)(?:da|di|per|a)\\s+(?=[\\d$€¥]|(?:vnd|usd|eur|chf|sfr|gbp|cny|jpy|krw|mxn|brl)\\h*)(.*)$");
    private static final Pattern ITALIAN_REFUSAL = Pattern.compile(
            "\\bnon\\s+(?:(?:lo|la|li|le|mi|ci|ne)\\s+)*(?:prendo|scelgo|compro|acquisto|ordino|voglio|vorrei|confermo|seleziono)\\b"
                    + "|\\bnon\\s+(?:desidero|voglio|intendo)\\s+(?:acquistare|comprare|ordinare|scegliere|confermare|prendere)\\b");
    private static final Pattern ITALIAN_QUESTION = Pattern.compile(
            "\\b(?:posso|potrei|si\\s+puo|e\\s+possibile|qual\\s*e|quale|quali|che|quanto|quanta|quanti)\\b.*\\?$");
    private static final Pattern ITALIAN_UNCONFIRMED_CHOICE = Pattern.compile(
            "\\b(?:il|la|lo|l['’]|un|una|uno|piano|pacchetto|tariffa|opzione|" + ITALIAN_ORDINAL_WORD + "|economic[oa]|conveniente|car[oa]|costos[oa])\\b.{0,20}\\b(?:o|oppure)\\b.*\\b(?:" + ITALIAN_ORDINAL_WORD + "|piano|pacchetto|tariffa|opzione|economic[oa]|conveniente|car[oa]|costos[oa])\\b"
                    + "|\\b(?:o|oppure)\\s+(?:il|la|lo|l['’])\\s*(?:" + ITALIAN_ORDINAL_WORD + "|piano|pacchetto|tariffa|opzione|pi[uù]\\s+(?:economic[oa]|car[oa]))\\b"
                    + "|\\boppure\\b.*\\b(?:" + ITALIAN_ORDINAL_WORD + "|piano|pacchetto|tariffa|opzione|economic[oa]|car[oa]|costos[oa])\\b"
                    + "|\\bse\\b.*\\b(?:" + ITALIAN_ORDINAL_WORD + "|piano|pacchetto|tariffa|opzione|economic[oa]|car[oa]|costos[oa])\\b"
                    + "|\\b(?:" + ITALIAN_ORDINAL_WORD + ")\\b.*\\b(?:e|o|oppure)\\s+(?:il|la|lo|l['’])\\s*(?:" + ITALIAN_ORDINAL_WORD + ")\\b");

    private static final Pattern PLURAL_CHOICE=Pattern.compile("(?:hai|2|ba|3|bon|4|nam|5|sau|6|nhung|cac|first\\s+(?:two|three)|two|three)\\s+(?:goi|cai|san pham|lua chon|options?|plans?|packages?)|(?:dos|dois|duas|2|tres|3|cuatro|quatro|4|cinco|5|seis|6)\\s+(?:primer[oa]s\\s+|primeir[oa]s\\s+)?(?:paquetes|planes|opciones|pacotes|planos|opcoes)|(?:zwei|2|drei|3|vier|4|funf|fuenf|5|sechs|6)\\s+(?:ersten?\\s+)?(?:tarife|pakete|optionen|angebote)|(?:due|2|tre|3|quattro|4|cinque|5|sei|6)\\s+(?:prim[ei]\\s+)?(?:piani|pacchetti|tariffe|opzioni|offerte)|(?:ال)?باقتين|(?:ال)?خيارين|(?:ال)?خطتين|(?:ال)?شريحتين|اول\\s+(?:باقتين|خيارين)|(?:2|اثنتين|اثنين|ثلاث)\\s+(?:باقات|خيارات|خطط)|(?:दो|तीन|चार)\\s+(?:प्लान|पैकेज|विकल्प)|(?:ສອງ|ສາມ)\\s*(?:ແພັກເກັດ|ແພັກ|ຕົວເລືອກ)|(?:ពីរ|បី)\\s*(?:កញ្ចប់|ជម្រើស)");
    private static final Pattern SET_MEMBERSHIP_PLURAL = Pattern.compile(
            "\\b(?:trong|cua|giua|tu|out\\s+of|from|of|among|between|(?:de|entre)\\s+(?:los|las|estos|estas|esos|esas|os|as|estes|estas|esses|essas)|(?:tra|di|fra)\\s+(?:i|le|questi|queste|quei|quelle)|aus\\s+(?:diesen|den)|das|dos)\\s+(?:(?:tat\\s+ca|all|the|these|those|may|cac|nhung)\\s+)*"
                    + "(?:hai|2|ba|3|bon|4|nam|5|sau|6|nhung|cac|two|three|dos|dois|duas|tres|cuatro|quatro|cinco|seis|zwei|drei|vier|funf|fuenf|due|tre|quattro|cinque|sei)\\s+(?:goi|cai|san pham|lua chon|options?|plans?|packages?|paquetes|planes|opciones|pacotes|planos|opcoes|tarife|pakete|optionen|angebote|piani|pacchetti|tariffe|opzioni|offerte)");
    private static final Pattern ORDINAL=Pattern.compile("(?:(?:goi|cai|lua chon|san pham)\\s*(?:(dau)(?:\\s+tien)?|(?:thu|so)?\\s*(mot|nhat|hai|ba|bon|tu|nam|sau|\\d{1,2}))|(?:(?<![a-z0-9])so\\s*(\\d{1,2})(?![a-z0-9.]))|(?:the\\s+)?(first|second|third|fourth|fifth|sixth|\\d{1,2}(?:st|nd|rd|th)?)\\s+(?:option|plan|package|one)|(?:option|plan|package)\\s*(?:number|no\\.?|#)?\\s*(\\d{1,2})|第\\s*([一二三四五六两兩\\d]{1,2})\\s*(?:个|個|款|种|種)?(?:套餐|方案)?)");
    private static final Pattern LIST_ITEM=Pattern.compile("(?m)^- ([A-Za-z0-9][A-Za-z0-9 ._-]{0,159}) — ");
    private static final Pattern SKU_CODE=Pattern.compile("(?i)(?<![a-z0-9])(?:(?:SKU\\s*[:=]?\\s*)?BLU-ESIM-[a-z0-9 ._-]{1,140}-[a-f0-9]{8}(?![a-z0-9])|SKU\\s*[:=]?\\s*[a-z0-9][a-z0-9_-]{1,159}|[a-z][a-z0-9]{1,31}(?=[a-z0-9-]*\\d)(?:-[a-z0-9]{1,32}){1,6}(?![a-z0-9-]))");
    private static final Pattern CHEAPEST_PREFERENCE=Pattern.compile(
            "\\b(?:cheapest|lowest\\s+price|least\\s+expensive)\\b"
            +"|re\\s+nhat|gia\\s+(?:thap|re)\\s+nhat|it\\s+tien\\s+nhat"
            +"|最便宜|价格最低|價格最低|价钱最低|價錢最低"
            +"|제일\\s*싼|가장\\s*(?:저렴|싼)|최저가"
            +"|一番安[いく]|最も安[いく]|最安|\\b(?:le moins cher|la moins chere|prix le plus bas)\\b"
            +"|\\b(?:(?:el|la|o|a)\\s+)?mais\\s+(?:barat[oa]|economic[oa])\\b|\\b(?:o|a)\\s+de\\s+menor\\s+preco\\b|\\bpreco\\s+mais\\s+baixo\\b"
            +"|\\b(?:(?:el|la)\\s+)?mas\\s+(?:barat[oa]|economic[oa])\\b|\\b(?:el|la)\\s+de\\s+menor\\s+precio\\b|\\bprecio\\s+mas\\s+bajo\\b"
            +"|\\b(?:g(?:u|ue)nstigste[nrs]?|billigste[nrs]?|preiswerteste[nrs]?|am\\s+g(?:u|ue)nstigsten|am\\s+billigsten|niedrigster\\s+preis)\\b"
            +"|\\b(?:(?:il|la)\\s+)?(?:pi[uù]\\s+(?:economic[oa]|conveniente|a\\s+buon\\s+mercato)|meno\\s+car[oa]|prezzo\\s+(?:pi[uù]\\s+)?basso)\\b"
            +"|ถูกที่สุด|ถูกสุด|ราคาถูกที่สุด|ราคาต่ำที่สุด|ราคาต่ำสุด|ประหยัดที่สุด"
            +"|सबसे\\s*(?:सस्ता|सस्ते|सस्ती|किफ\u093Cायती|कम\\s*कीमत)|ຖືກທີ່ສຸດ|ລາຄາຖືກທີ່ສຸດ|ປະຢັດທີ່ສຸດ|ລາຄາຕ່ຳທີ່ສຸດ|ថោកបំផុត|តម្លៃថោកបំផុត|តម្លៃទាបបំផុត|(?<![\\p{L}\\d])(?:ال)?ارخص|اقل\\s*سعر");
    private static final Pattern HIGHEST_DATA_PREFERENCE=Pattern.compile(
            "\\b(?:highest\\s+data|most\\s+data|largest\\s+data|biggest\\s+data|max(?:imum)?\\s+data)\\b"
            +"|nhieu\\s+(?:data|du\\s+lieu|dung\\s+luong)\\s+nhat|(?:data|du\\s+lieu|dung\\s+luong)\\s+(?:nhieu|lon|cao)\\s+nhat"
            +"|流量最多|流量最大|流量最高|網路最多|上網量最多|容量最大|数据最多|數據最多"
            +"|데이터(?:가|이)?\\s*(?:제일|가장)\\s*많|가장\\s*많은\\s*데이터|최대\\s*데이터"
            +"|データ(?:が|の)?\\s*一番多|最大データ|\\b(?:le plus de donnees|le plus de data|la plus grande quantite de donnees)\\b|容量(?:が|の)?\\s*一番多"
            +"|\\b(?:(?:el|la|o|a)\\s+)?(?:com\\s+)?mais\\s+(?:dados|gigas|capacidade)\\b|\\bmaior\\s+(?:quantidade|volume)\\s+de\\s+dados\\b"
            +"|\\b(?:(?:el|la)\\s+)?(?:con\\s+)?mas\\s+(?:datos|gigas|capacidad)\\b|\\bmayor\\s+(?:cantidad|volumen)\\s+de\\s+datos\\b"
            +"|\\b(?:meiste[ns]?\\s+(?:daten|datenvolumen|gb|gigabytes?)|gr(?:o|oe)sstes?\\s+datenvolumen|maximales?\\s+datenvolumen|mit\\s+dem\\s+meisten\\s+datenvolumen)\\b"
            +"|\\b(?:(?:il|la)\\s+)?(?:con\\s+pi[uù]\\s+(?:dati|giga)|pi[uù]\\s+(?:dati|giga)|maggior\\s+(?:quantit[aà]\\s+di\\s+dati|volume\\s+di\\s+dati|numero\\s+di\\s+giga)|massimo\\s+(?:di\\s+dati|volume\\s+dati))\\b"
            +"|(?:เน็ต|ดาต้า|อินเทอร์เน็ต|ข้อมูล)(?:เยอะ|มาก|สูง)ที่สุด|(?:ได้)?(?:เน็ต|ดาต้า|ข้อมูล)เยอะสุด|ปริมาณข้อมูลมากที่สุด"
            +"|सबसे\\s*(?:ज\u093C्यादा|ज्यादा|अधिक)\\s*(?:डेटा|जीबी|इंटरनेट)|अधिकतम\\s*(?:डेटा|जीबी)|(?:ເນັດ|ຂໍ້ມູນ|ດາຕ້າ)\\s*(?:ຫຼາຍ|ຫລາຍ|ສູງ)ທີ່ສຸດ|(?:ទិន្នន័យ|អ៊ីនធឺណិត|ជី)\\s*(?:ច្រើន|ខ្ពស់)បំផុត|(?:اكبر|اكثر|اعلي)\\s*(?:حجم\\s*|كمي[ةه]\\s*)?(?:بيانات|انترنت|نت|جيجا)|اقصي\\s*(?:بيانات|انترنت)");
    private static final Pattern HIGHEST_PRICE_PREFERENCE = Pattern.compile(
            "\\b(?:most\\s+expensive|highest\\s+price|priciest|top\\s+price)\\b"
            + "|\\b(?:dat\\s+nhat|mac\\s+nhat|gia\\s+cao\\s+nhat|nhieu\\s+tien\\s+nhat|cao\\s+cap\\s+nhat)\\b"
            + "|最贵|最貴|价格最高|價格最高|价钱最高|價錢最高"
            + "|제일\\s*비싼|가장\\s*비싼|최고가|가격이\\s*(?:제일|가장)\\s*높은"
            + "|一番高[いく]|最も高[いく]|最高値|価格が一番高"
            + "|\\b(?:le\\s+plus\\s+cher|la\\s+plus\\s+chere|prix\\s+le\\s+plus\\s+eleve|tarif\\s+le\\s+plus\\s+eleve)\\b"
            + "|\\b(?:(?:el|la|o|a)\\s+)?mais\\s+car[oa]\\b|\\b(?:o|a)\\s+de\\s+maior\\s+preco\\b|\\bpreco\\s+mais\\s+alto\\b"
            + "|\\b(?:(?:el|la)\\s+)?mas\\s+car[oa]\\b|\\b(?:el|la)\\s+de\\s+mayor\\s+precio\\b|\\bprecio\\s+mas\\s+alto\\b"
            + "|\\b(?:teuerste[nrs]?|am\\s+teuersten|h(?:o|oe)chster\\s+preis)\\b"
            + "|\\b(?:(?:il|la)\\s+)?(?:pi[uù]\\s+(?:car[oa]|costos[oa])|prezzo\\s+(?:pi[uù]\\s+)?alto)\\b"
            + "|แพงที่สุด|แพงสุด|ราคาแพงที่สุด|ราคาแพงสุด|ราคาสูงสุด|ราคาสูงที่สุด"
            + "|सबसे\\s*(?:महंगा|महँगा|महंगे|महँगे|महंगी)|ແພງທີ່ສຸດ|ລາຄາແພງທີ່ສຸດ|ລາຄາສູງທີ່ສຸດ|ថ្លៃបំផុត|តម្លៃថ្លៃបំផុត|តម្លៃខ្ពស់បំផុត|(?<![\\p{L}\\d])(?:ال)?اغلي|اعلي\\s*سعر");
    private static final Pattern DEICTIC_THIS_PLAN=Pattern.compile(
            "\\b(?:goi\\s+nay|goi\\s+do|cai\\s+nay|cai\\s+do|loai\\s+nay|loai\\s+do|lua\\s+chon\\s+nay)\\b"
            +"|\\b(?:this|that)\\s+(?:one|plan|package|option|esim)\\b"
            +"|\\b(?:celui[- ]ci|celui[- ]la|ce forfait|cette offre)\\b"
            +"|\\b(?:(?:est[ea]|es[ea]|ess[ea])\\s+(?:plan|plano|paquete|pacote|opcion|opcao|esim|oferta)|est[ea]\\s+mesm[oa]|(?:fico\\s+com|escolho|levo|compro|quero|da-?me|pode\\s+ser)\\s+(?:est[ea]|ess[ea]))\\b"
            +"|\\b(?:(?:est[ea]|es[ea])\\s+(?:plan|paquete|opcion|esim|oferta)|est[ea]\\s+mism[oa]|(?:me\\s+quedo\\s+con|quiero|elijo|tomo|me\\s+llevo|compro|dame|ponme)\\s+est[ea])\\b"
            +"|\\b(?:dies(?:e[rnms]?)\\s+(?:tarif|paket|option|esim|angebot)|(?:ich\\s+)?(?:nehme|wahle|bestelle|kaufe|mochte|will)\\s+dies(?:e[nms]?)|genau\\s+dies(?:e[nms]?))\\b"
            +"|\\b(?:quest[oa]\\s+(?:piano|pacchetto|tariffa|opzione|esim|offerta)|(?:prendo|scelgo|compro|acquisto|voglio|vorrei|confermo)\\s+quest[oa])\\b|这个|這個|这款|這款|这一款|這一款|那个|那個|那款|這個方案|這方案|那個方案|那方案"
            +"|이걸로|이걸|이것|이\\s*요금제|이\\s*상품|그걸로|그\\s*요금제|그\\s*상품"
            +"|これに|これを|このプラン|これにする|これにしま|この商品|それに|それを|そのプラン");
    private static final Pattern EXPLICIT_CLOSE_VERB=Pattern.compile(
            "\\b(?:chot\\s+(?:don|goi|cai|lua\\s+chon|luon|nhe|nha|di|giup|cho)|chot\\s+don|^chot[!., ]*$|dat\\s*(?:mua|hang|don|goi)|len\\s*don|dat\\s+(?:cho\\s+(?:minh|toi)|luon))\\b"
            +"|\\b(?:place\\s+(?:an\\s+|the\\s+|my\\s+)?order|confirm\\s+(?:this|that|the|my)?\\s*(?:order|plan|package|selection|choice)|i(?:'ll|\\s+will)\\s+take\\s+(?:it|this|that)|go\\s+with\\s+(?:this|that)\\s+(?:one|plan|package|option))\\b"
            +"|\\b(?:confirm(?:o|ar)\\s+(?:el\\s+|mi\\s+|est[ea]\\s+)?(?:pedido|plan|paquete|opcion|compra)|(?:hacer|realizar)\\s+(?:el\\s+)?pedido|pasar\\s+a\\s+comprar)\\b"
            +"|\\b(?:confirm(?:o|ar)\\s+(?:o\\s+|meu\\s+|est[ea]\\s+)?(?:pedido|plano|pacote|opcao|compra)|(?:fazer|realizar|fechar|finalizar)\\s+(?:o\\s+)?pedido|avancar\\s+para\\s+a\\s+compra)\\b"
            +"|\\b(?:bestellung\\s+(?:aufgeben|abschliessen|bestatigen)|jetzt\\s+(?:bestellen|kaufen)|ich\\s+bestatige\\s+(?:die\\s+bestellung|den\\s+tarif|diesen\\s+tarif|meine\\s+auswahl)|(?:tarif|paket|auswahl|bestellung)\\s+bestatigen)\\b"
            +"|\\b(?:conferm(?:o|are)\\s+(?:l['’]|il\\s+|la\\s+|il\\s+mio\\s+|quest[oa]\\s+)?(?:ordine|piano|pacchetto|tariffa|opzione|scelta|acquisto)|(?:effettuare|fare|completare|concludere|inviare)\\s+(?:l['’]|un\\s+)?ordine|ordino\\s+(?:ora|subito)|procedi(?:amo)?\\s+(?:con\\s+)?(?:l['’]|all['’])(?:ordine|acquisto))\\b"
            +"|下单|下單|提交订单|提交訂單|确认订单|確認訂單|確認下單|立即订购|立即訂購|就订这|就訂這|就选这|就選這|就买这|就買這|訂這個|選這個|買這個|就要這個"
            +"|주문할게|주문하겠|주문하고\\s*싶|주문할래|주문\\s*(?:해\\s*주|진행|확정)|이걸로\\s*(?:할게|주세|구매|주문|결정)|(?:요금제|상품)으로\\s*(?:할게|주세|주문)"
            +"|\\b(?:je confirme (?:la commande|mon choix)|je passe commande)\\b|注文したい|注文します|注文お願い|申し込|これに(?:します|する|決めた)|この(?:プラン|商品)に(?:します|する)|購入したい|購入します");
    private static final Pattern PURE_PRICE_OR_INFO_QUESTION=Pattern.compile(
            "gia\\s+bao\\s+nhieu|bao\\s+nhieu\\s+tien|\\b(?:gia|chi\\s+tiet|thong\\s+tin)\\s+(?:cua\\s+)?(?:goi|sku)|xem\\s+(?:lai|chi\\s+tiet|them)|\\bgoi\\s+nao\\b|co\\s+goi\\s+nao|so\\s+sanh|\\b(?:khac\\s+gi|khac\\s+nhau|so\\s+voi|hon\\s+gi)\\b"
            +"|\\b(?:how\\s+much|price\\s+(?:for|of)|what(?:'s|\\s+is)\\s+the\\s+price|cost\\s+of|tell\\s+me\\s+(?:more|about)|details\\s+(?:of|for|about)|which\\s+(?:one|plan|package)|what\\s+(?:one|plan|package)|compare|show\\s+(?:me\\s+)?(?:again|details))\\b"
            +"|\\b(?:cuanto\\s+(?:cuesta|vale)|cual\\s+es\\s+el\\s+precio|que\\s+precio\\s+tiene|mas\\s+(?:detalles|informacion)|detalles\\s+(?:de|del)|comparar)\\b"
            +"|\\b(?:quanto\\s+(?:custa|vale)|qual\\s+e\\s+o\\s+preco|que\\s+preco\\s+tem|mais\\s+(?:detalhes|informacoes)|detalhes\\s+(?:de|do|da)|comparar)\\b"
            +"|\\b(?:wie\\s*viel\\s+kostet|was\\s+kostet|wie\\s+hoch\\s+ist\\s+der\\s+preis|preis\\s+(?:fur|fuer|von)|mehr\\s+(?:details|informationen)|details\\s+(?:zu|uber)|vergleichen)\\b"
            +"|\\b(?:quanto\\s+(?:costa|viene)|qual\\s*e\\s+il\\s+prezzo|che\\s+prezzo\\s+ha|prezzo\\s+(?:di|del|della)|maggiori\\s+(?:dettagli|informazioni)|dettagli\\s+(?:su|di|del)|confronta(?:re)?)\\b"
            +"|价格是多少|價格是多少|多少钱|多少錢|什么价格|什麼價格|價錢|怎么卖|怎麼賣|哪款|哪个|哪個|哪個方案|什麼方案|這個方案|详情|詳情|详细|詳細|比较|比較|呢[？?]?$"
            +"|가격이\\s*얼마|가격은\\s*얼마|얼마인가요|얼마예요|얼마에요|가격\\s*알려|상세\\s*정보|자세히|어떤\\s*(?:요금제|상품)|뭐가\\s*(?:제일|가장)|비교"
            +"|\\b(?:combien coute|quel est le prix|comparer|prix de ce forfait)\\b|価格を教えて|いくらです|料金を教えて|値段を教えて|詳細を教えて|詳しく|どのプラン|どれが|比較|について教えて");
    private static final Pattern SPANISH_POLITE_OPTION = Pattern.compile(
            "^(?:(?:el|la)\\s+)?(?:" + SPANISH_ORDINAL_WORD + ")\\s+(?:paquete|plan|opcion|esim),?\\s+(?:por\\s+favor|porfa|gracias)[.!]*$");
    private static final Pattern PORTUGUESE_POLITE_OPTION = Pattern.compile(
            "^(?:(?:o|a)\\s+)?(?:" + PORTUGUESE_ORDINAL_WORD + ")\\s+(?:pacote|plano|opcao|esim),?\\s+(?:por\\s+favor|obrigad[oa])[.!]*$");
    private static final Pattern GERMAN_POLITE_OPTION = Pattern.compile(
            "^(?:(?:d(?:er|ie|as|en))\\s+)?(?:" + GERMAN_ORDINAL_WORD + ")\\s+(?:tarif|paket|option|esim),?\\s+(?:bitte|danke|vielen\\s+dank)[.!]*$"
                    + "|^(?:tarif|paket|option)\\s*(?:nr\\.?|nummer|#)?\\s*[1-6],?\\s+(?:bitte|danke|vielen\\s+dank)[.!]*$");
    private static final Pattern ITALIAN_POLITE_OPTION = Pattern.compile(
            "^(?:(?:il|la|lo|l['’])\\s*)?(?:" + ITALIAN_ORDINAL_WORD + ")\\s+(?:piano|pacchetto|tariffa|opzione|esim),?\\s+(?:per\\s+favore|per\\s+cortesia|grazie(?:\\s+mille)?)[.!]*$"
                    + "|^(?:piano|pacchetto|tariffa|opzione)\\s*(?:numero|num\\.?|n\\.?|#)?\\s*[1-6],?\\s+(?:per\\s+favore|per\\s+cortesia|grazie(?:\\s+mille)?)[.!]*$");
    private static final Pattern FRENCH_REFUSAL = Pattern.compile(
            "\\bn(?:e\\s+(?:(?:le|la|les|m['’]|t['’]|vous|nous|en|y)\\s+|l['’])?|['’])"
                    + "(?:prends|prenez|choisis|choisissez|commande|commandez|confirme|confirmez|passe|passez|achete|achetez|veux|voulez|souhaite|souhaitez|vais|allez)\\s+"
                    + "(?:pas|plus|jamais|aucun(?:e)?|rien)\\b"
                    + "|\\b(?:je|nous|on|vous)\\s+(?:(?:le|la|les|en)\\s+|l['’])?(?:prends|prenez|choisis|choisissez|commande|commandez|confirme|confirmez|veux|voulez|souhaite|souhaitez|achete|achetez)\\s+"
                    + "(?:pas|plus|jamais|aucun(?:e)?|rien)\\b");
    private static final Pattern ORDER_SELECTION_VERB=Pattern.compile(
            "\\b(?:lay|chon|dat|mua|chot|cho\\s+(?:minh|toi|em|anh|chi))\\b"
            +"|\\b(?:take|choose|pick|select|buy|order|book|get|want|prefer|go\\s+with|confirm|would\\s+like|'d\\s+like)\\b"
            +"|\\b(?:quiero|quisiera|me\\s+gustaria|elijo|elegir|selecciono|seleccionar|escojo|escoger|tomo|tomar|llevo|llevar|me\\s+llevo|me\\s+quedo\\s+con|compro|comprar|pido|pedir|ordenar|ordeno|confirmo|confirmar|dame|ponme)\\b"
            +"|\\b(?:quero|queria|gostaria|escolho|escolher|seleciono|selecionar|levo|levar|fico\\s+com|ficar\\s+com|compro|comprar|peco|pedir|encomendo|encomendar|confirmo|confirmar|da-?me|manda)\\b"
            +"|\\b(?:nehme|nehmen|wahle|wahlen|auswahlen|kaufe|kaufen|bestelle|bestellen|buche|buchen|bestatige|bestatigen|mochte|h(?:a|ae)tte\\s+gern(?:e)?|ich\\s+will)\\b"
            +"|\\b(?:prendo|prendere|scelgo|scegliere|seleziono|selezionare|compro|comprare|acquisto|acquistare|ordino|ordinare|confermo|confermare|voglio|vorrei|preferisco|scelga)\\b"
            +"|我要|我选|我選|(?:^|[\\s，,。])選(?!項)|我买|我買|选择|選擇|选用|選用|购买|購買|买|買|订购|訂購|预订|預訂|拿|就用|就这|就這"
            +"|주세|할게|하겠|할래|선택|고르|골라|구매|주문|살게|사겠|사고\\s*싶|원해|원합|필요"
            +"|\\b(?:prends|prendre|choisis|choisir|achete|acheter|commande|commander|confirme)\\b|くださ|頂|いただ|選び|選ん|選択|購入|買|注文|申し込|欲し|ほし|にしま|にする|がいい|でお願い");

    private static final Pattern BARE_ORDER_CLOSE=Pattern.compile(
            "^(?:(?:ok|okay|vang|da|roi|u|minh|toi|em|cho\\s+(?:minh|toi)|vui\\s+long|i(?:'ll|\\s+will)?|please|let'?s|we|si|sim|vale|de\\s+acuerdo|de\\s+acordo|entonces|entao|combinado|certo|por\\s+favor|yo|eu|ja|einverstanden|gut|dann|bitte|ich|va\\s+bene|d['’ ]accordo|allora|perfetto|per\\s+favore|io|我要|我想|请|請|我|네|예|그럼|はい|じゃ|では|да|хорошо|тогда|пожалуйста|я)\\s*)*"
            +"(?:chot(?:\\s+(?:don|luon|nha|nhe|di|a))?|dat\\s*(?:mua|hang|don)(?:\\s+luon)?|len\\s*don"
            +"|place\\s+(?:an\\s+|the\\s+|my\\s+)?order|confirm\\s+(?:the\\s+|my\\s+)?order|checkout"
            +"|confirm(?:o|ar)\\s+(?:el\\s+|mi\\s+)?pedido|(?:hacer|realizar)\\s+(?:el\\s+)?pedido"
            +"|confirm(?:o|ar)\\s+(?:o\\s+|meu\\s+)?pedido|(?:fazer|realizar|fechar|finalizar)\\s+(?:o\\s+)?pedido"
            +"|bestellung\\s+(?:aufgeben|abschliessen|bestatigen)|ich\\s+bestelle|jetzt\\s+bestellen|bestatige\\s+(?:die\\s+)?bestellung"
            +"|conferm(?:o|are)\\s+(?:l['’]|il\\s+mio\\s+)?ordine|(?:effettuare|fare|concludere|inviare)\\s+(?:l['’])?ordine|ordino\\s+(?:ora|subito)"
            +"|下单|下單|提交订单|提交訂單|确认订单|確認訂單|確認下單"
            +"|주문할게(?:요)?|주문하겠(?:습니다|어요)?|주문할래(?:요)?|주문해\\s*주세(?:요)?|주문\\s*진행(?:할게요|해\\s*주세요)?"
            +"|注文したい(?:です)?|注文します|注文お願い(?:します)?|申し込みたい(?:です)?|申し込みます|je passe commande|je confirme la commande"
            +"|подтверждаю|оформляю|(?:подтвердить|оформить)\\s+заказ)"
            +"(?:\\s*(?:nhe|nha|di|a|luon|giup\\s+(?:minh|toi)|cho\\s+(?:minh|toi)|please|now|por\\s+favor|porfa|gracias|obrigad[oa]|bitte|danke|vielen\\s+dank|jetzt|per\\s+favore|per\\s+cortesia|grazie(?:\\s+mille)?|ora|subito|吧|了|요|ください|お願いします|пожалуйста|ครับ|ค่ะ|คะ|นะ))*"
            +"[!.,? ]*$");

    public static boolean isBareOrderClose(String text) {
        if (text == null || text.isBlank()) return false;
        return ThaiSalesInput.bareOrder(text)
                || HindiSalesInput.bareOrder(text)
                || LaoSalesInput.bareOrder(text)
                || KhmerSalesInput.bareOrder(text)
                || ArabicSalesInput.bareOrder(text)
                || BARE_ORDER_CLOSE.matcher(ProductCatalogService.normalize(text)).matches();
    }

    public static Preference preference(String text) {
        if (text == null || text.isBlank()) return Preference.NONE;
        String normalized = ProductCatalogService.normalize(text);
        boolean russian = RussianSalesInput.enabled(normalized);
        boolean cheapest = CHEAPEST_PREFERENCE.matcher(normalized).find()
                || russian && RUSSIAN_CHEAPEST.matcher(normalized).find();
        boolean highestData = HIGHEST_DATA_PREFERENCE.matcher(normalized).find()
                || russian && RUSSIAN_HIGHEST_DATA.matcher(normalized).find();
        boolean highestPrice = HIGHEST_PRICE_PREFERENCE.matcher(normalized).find()
                || russian && RUSSIAN_HIGHEST_PRICE.matcher(normalized).find();
        int matches = (cheapest ? 1 : 0) + (highestData ? 1 : 0) + (highestPrice ? 1 : 0);
        if (matches != 1) return Preference.NONE;
        if (cheapest) return Preference.CHEAPEST;
        if (highestData) return Preference.HIGHEST_DATA;
        return Preference.HIGHEST_PRICE;
    }

    public static PriceChoice priceChoice(String text) {
        if (text == null || text.isBlank()) return null;
        String normalized = ProductCatalogService.normalize(text);
        if (Pattern.compile("(?iu)\\bbudget\\b|งบ(?:ประมาณ)?|बजट|ງົບ(?:ປະມານ)?|ថវិកា|(?:ب)?ميزاني[ةه]").matcher(normalized).find()) {
            return null;
        }
        if (ThaiSalesInput.enabled(text)) return ThaiSalesInput.priceChoice(text);
        if (HindiSalesInput.enabled(text)) return HindiSalesInput.priceChoice(text);
        if (LaoSalesInput.enabled(text)) return LaoSalesInput.priceChoice(text);
        if (KhmerSalesInput.enabled(text)) return KhmerSalesInput.priceChoice(text);
        if (ArabicSalesInput.enabled(text)) return ArabicSalesInput.priceChoice(text);
        var spanishPrice = SPANISH_PRICE_CHOICE.matcher(normalized);
        if (spanishPrice.find() && !SPANISH_REFUSAL.matcher(normalized).find()
                && !SPANISH_QUESTION.matcher(normalized).find()
                && !SPANISH_UNCONFIRMED_CHOICE.matcher(normalized).find()) {
            String amountText = SpanishSalesInput.money(normalized);
            var converted = SPANISH_PRICE_CHOICE.matcher(amountText);
            var value = new ProductBudgetInput.State();
            value.apply(converted.find() ? converted.group(1) : spanishPrice.group(1));
            var budget = value.value();
            if (budget != null) return new PriceChoice(budget.amount(), budget.currencyCode());
            return (value.amount != null || value.currency != null) ? new PriceChoice(null, null) : null;
        }
        var portuguesePrice = PORTUGUESE_PRICE_CHOICE.matcher(normalized);
        if (portuguesePrice.find() && !PORTUGUESE_REFUSAL.matcher(normalized).find()
                && !PORTUGUESE_QUESTION.matcher(normalized).find()
                && !PORTUGUESE_UNCONFIRMED_CHOICE.matcher(normalized).find()) {
            String amountText = PortugueseSalesInput.money(normalized);
            var converted = PORTUGUESE_PRICE_CHOICE.matcher(amountText);
            var value = new ProductBudgetInput.State();
            value.apply(converted.find() ? converted.group(1) : portuguesePrice.group(1));
            var budget = value.value();
            if (budget != null) return new PriceChoice(budget.amount(), budget.currencyCode());
            return (value.amount != null || value.currency != null) ? new PriceChoice(null, null) : null;
        }
        var germanPrice = GERMAN_PRICE_CHOICE.matcher(normalized);
        if (germanPrice.find() && !GERMAN_REFUSAL.matcher(normalized).find()
                && !GERMAN_QUESTION.matcher(normalized).find()
                && !GERMAN_UNCONFIRMED_CHOICE.matcher(normalized).find()) {
            String amountText = GermanSalesInput.money(normalized);
            var converted = GERMAN_PRICE_CHOICE.matcher(amountText);
            var value = new ProductBudgetInput.State();
            value.apply(converted.find() ? converted.group(1) : germanPrice.group(1));
            var budget = value.value();
            if (budget != null) return new PriceChoice(budget.amount(), budget.currencyCode());
            return (value.amount != null || value.currency != null) ? new PriceChoice(null, null) : null;
        }
        var italianPrice = ITALIAN_PRICE_CHOICE.matcher(normalized);
        if (italianPrice.find() && !ITALIAN_REFUSAL.matcher(normalized).find()
                && !ITALIAN_QUESTION.matcher(normalized).find()
                && !ITALIAN_UNCONFIRMED_CHOICE.matcher(normalized).find()) {
            String amountText = ItalianSalesInput.money(normalized);
            var converted = ITALIAN_PRICE_CHOICE.matcher(amountText);
            var value = new ProductBudgetInput.State();
            value.apply(converted.find() ? converted.group(1) : italianPrice.group(1));
            var budget = value.value();
            if (budget != null) return new PriceChoice(budget.amount(), budget.currencyCode());
            return (value.amount != null || value.currency != null) ? new PriceChoice(null, null) : null;
        }
        if (!RussianSalesInput.enabled(normalized) || !RUSSIAN_CHOICE.matcher(normalized).find()
                || RUSSIAN_UNCONFIRMED_CHOICE.matcher(normalized).find()) return null;
        var price = RUSSIAN_PRICE_CHOICE.matcher(normalized);
        if (!price.find()) return null;
        String amountText = RussianSalesInput.money(normalized);
        if (amountText.contains(RussianSalesInput.UNCONFIRMED_CURRENCY)) return new PriceChoice(null, null);
        var converted = RUSSIAN_PRICE_CHOICE.matcher(amountText);
        var value = new ProductBudgetInput.State();
        value.apply(converted.find() ? converted.group(1) : price.group(1));
        var budget = value.value();
        if (budget != null) return new PriceChoice(budget.amount(), budget.currencyCode());
        return (value.amount != null || value.currency != null) ? new PriceChoice(null, null) : null;
    }

    public static String quoteSignature(ProductFacts fact) {
        if (fact.sellingPrice() == null || fact.currencyCode() == null) return null;
        String quote = fact.sku() + "\n" + fact.currencyCode() + "\n" + fact.sellingPrice().stripTrailingZeros().toPlainString();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(quote.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", impossible);
        }
    }

    public static boolean isDeicticThisPlan(String text) {
        if (text == null || text.isBlank()) return false;
        String normalized = ProductCatalogService.normalize(text);
        return ThaiSalesInput.thisPlan(text)
                || HindiSalesInput.thisPlan(text)
                || LaoSalesInput.thisPlan(text)
                || KhmerSalesInput.thisPlan(text)
                || ArabicSalesInput.thisPlan(text)
                || DEICTIC_THIS_PLAN.matcher(normalized).find()
                || RussianSalesInput.enabled(normalized) && normalized.matches(".*(?<!\\p{L})(?:(?:этот|тот)\\s+(?:пакет|тариф|вариант|план)|(?:эт[ау]|т[ау])\\s+(?:e-?sim|симк?[ау]|опци[яю])|это\\s+предложение)(?!\\p{L}).*");
    }

    public static boolean isOrderSelection(String text) {
        if (text == null || text.isBlank()) return false;
        String normalized = ProductCatalogService.normalize(text);
        if (ThaiSalesInput.enabled(normalized)) {
            if (ThaiSalesInput.confirmedChoice(text)) {
                return !ProductQueryParser.isSupportQuery(normalized)
                        && (ThaiSalesInput.bareOrder(text) || ThaiSalesInput.thisPlan(text) || ThaiSalesInput.ordinal(text) != null
                            || ThaiSalesInput.priceChoice(text) != null || preference(text) != Preference.NONE
                            || SKU_CODE.matcher(text).find());
            }
            if (ThaiSalesInput.hasChoiceVerb(text) || ThaiSalesInput.isUnconfirmed(text)) {
                return false;
            }
        }
        if (HindiSalesInput.enabled(text)) {
            if (HindiSalesInput.confirmedChoice(text)) {
                return !ProductQueryParser.isSupportQuery(normalized)
                        && (HindiSalesInput.bareOrder(text) || HindiSalesInput.thisPlan(text) || HindiSalesInput.ordinal(text) != null
                            || HindiSalesInput.priceChoice(text) != null || preference(text) != Preference.NONE
                            || SKU_CODE.matcher(text).find());
            }
            if (HindiSalesInput.hasChoiceVerb(text) || HindiSalesInput.isUnconfirmed(text)) {
                return false;
            }
        }
        if (LaoSalesInput.enabled(text)) {
            if (LaoSalesInput.confirmedChoice(text)) {
                return !ProductQueryParser.isSupportQuery(normalized)
                        && (LaoSalesInput.bareOrder(text) || LaoSalesInput.thisPlan(text) || LaoSalesInput.ordinal(text) != null
                            || LaoSalesInput.priceChoice(text) != null || preference(text) != Preference.NONE
                            || SKU_CODE.matcher(text).find());
            }
            if (LaoSalesInput.hasChoiceVerb(text) || LaoSalesInput.isUnconfirmed(text)) {
                return false;
            }
        }
        if (KhmerSalesInput.enabled(text)) {
            if (KhmerSalesInput.confirmedChoice(text)) {
                return !ProductQueryParser.isSupportQuery(normalized)
                        && (KhmerSalesInput.bareOrder(text) || KhmerSalesInput.thisPlan(text) || KhmerSalesInput.ordinal(text) != null
                            || KhmerSalesInput.priceChoice(text) != null || preference(text) != Preference.NONE
                            || SKU_CODE.matcher(text).find());
            }
            if (KhmerSalesInput.hasChoiceVerb(text) || KhmerSalesInput.isUnconfirmed(text)) {
                return false;
            }
        }
        if (ArabicSalesInput.enabled(text)) {
            if (ArabicSalesInput.confirmedChoice(text)) {
                return !ProductQueryParser.isSupportQuery(normalized)
                        && (ArabicSalesInput.bareOrder(text) || ArabicSalesInput.thisPlan(text) || ArabicSalesInput.ordinal(text) != null
                            || ArabicSalesInput.priceChoice(text) != null || preference(text) != Preference.NONE
                            || SKU_CODE.matcher(text).find());
            }
            if (ArabicSalesInput.hasChoiceVerb(text) || ArabicSalesInput.isUnconfirmed(text)) {
                return false;
            }
        }
        if (FRENCH_REFUSAL.matcher(normalized).find() || SPANISH_REFUSAL.matcher(normalized).find()
                || PORTUGUESE_REFUSAL.matcher(normalized).find() || GERMAN_REFUSAL.matcher(normalized).find()
                || ITALIAN_REFUSAL.matcher(normalized).find()
                || HindiSalesInput.enabled(text) && HindiSalesInput.no(text)
                || LaoSalesInput.enabled(text) && LaoSalesInput.no(text)
                || KhmerSalesInput.enabled(text) && KhmerSalesInput.no(text)
                || ArabicSalesInput.enabled(text) && ArabicSalesInput.no(text)) return false;
        if (!EXPLICIT_CLOSE_VERB.matcher(normalized).find()
                && (text.strip().endsWith("؟")
                || SPANISH_QUESTION.matcher(normalized).find() || SPANISH_UNCONFIRMED_CHOICE.matcher(normalized).find()
                || PORTUGUESE_QUESTION.matcher(normalized).find() || PORTUGUESE_UNCONFIRMED_CHOICE.matcher(normalized).find()
                || GERMAN_QUESTION.matcher(normalized).find() || GERMAN_UNCONFIRMED_CHOICE.matcher(normalized).find()
                || ITALIAN_QUESTION.matcher(normalized).find() || ITALIAN_UNCONFIRMED_CHOICE.matcher(normalized).find())) {
            return false;
        }
        if (RussianSalesInput.enabled(normalized)) {
            if (RUSSIAN_UNCONFIRMED_CHOICE.matcher(normalized).find()
                    || ProductQueryParser.isSupportQuery(normalized)) return false;
            if (RUSSIAN_POLITE_OPTION.matcher(normalized).matches()) return true;
            return (RUSSIAN_CHOICE.matcher(normalized).find() || isBareOrderClose(text))
                    && (isBareOrderClose(text) || priceChoice(text) != null || isDeicticThisPlan(text)
                        || ordinal(text) != null || preference(text) != Preference.NONE || SKU_CODE.matcher(text).find());
        }
        if (EXPLICIT_CLOSE_VERB.matcher(normalized).find() || SPANISH_POLITE_OPTION.matcher(normalized).matches()
                || PORTUGUESE_POLITE_OPTION.matcher(normalized).matches()
                || GERMAN_POLITE_OPTION.matcher(normalized).matches()
                || ITALIAN_POLITE_OPTION.matcher(normalized).matches()) return true;
        if (PURE_PRICE_OR_INFO_QUESTION.matcher(normalized).find() || ProductQueryParser.isSupportQuery(normalized)) return false;
        if (!ORDER_SELECTION_VERB.matcher(normalized).find()) return false;
        return isDeicticThisPlan(text)
                || ordinal(text) != null
                || priceChoice(text) != null
                || preference(text) != Preference.NONE
                || SKU_CODE.matcher(text).find();
    }

    public static Integer ordinal(String text) {
        if (ThaiSalesInput.enabled(text)) {
            Integer thai = ThaiSalesInput.ordinal(text);
            if (thai != null) return thai;
        }
        if (HindiSalesInput.enabled(text)) {
            Integer hindi = HindiSalesInput.ordinal(text);
            if (hindi != null) return hindi;
        }
        if (LaoSalesInput.enabled(text)) {
            Integer lao = LaoSalesInput.ordinal(text);
            if (lao != null) return lao;
        }
        if (KhmerSalesInput.enabled(text)) {
            Integer khmer = KhmerSalesInput.ordinal(text);
            if (khmer != null) return khmer;
        }
        if (ArabicSalesInput.enabled(text)) {
            Integer arabic = ArabicSalesInput.ordinal(text);
            if (arabic != null) return arabic;
        }
        String normalized=ProductCatalogService.normalize(text);
        String withoutSetContext = SET_MEMBERSHIP_PLURAL.matcher(normalized).replaceAll(" ");
        if(PLURAL_CHOICE.matcher(withoutSetContext).find())return null;
        if (RussianSalesInput.enabled(normalized)) {
            var russian = RUSSIAN_ORDINAL.matcher(normalized);
            if (russian.find()) {
                if (russian.group(2) != null) return Integer.valueOf(russian.group(2));
                return switch (russian.group(1)) {
                    case "первый", "первая", "первое", "первую" -> 1;
                    case "второй", "вторая", "второе", "вторую" -> 2;
                    case "третий", "третья", "третье", "третью" -> 3;
                    case "четвертый", "четвертая", "четвертое", "четвертую", "четвёртый", "четвёртая", "четвёртое", "четвёртую" -> 4;
                    case "пятый", "пятая", "пятое", "пятую" -> 5;
                    default -> 6;
                };
            }
        }
        var spanish = SPANISH_ORDINAL.matcher(withoutSetContext);
        if (spanish.find()) {
            if (spanish.group(2) != null) return Integer.valueOf(spanish.group(2));
            return switch (spanish.group(1)) {
                case "primer", "primero", "primera" -> 1;
                case "segundo", "segunda" -> 2;
                case "tercer", "tercero", "tercera" -> 3;
                case "cuarto", "cuarta" -> 4;
                case "quinto", "quinta" -> 5;
                default -> 6;
            };
        }
        var portuguese = PORTUGUESE_ORDINAL.matcher(withoutSetContext);
        if (portuguese.find()) {
            if (portuguese.group(2) != null) return Integer.valueOf(portuguese.group(2));
            return switch (portuguese.group(1)) {
                case "primeiro", "primeira" -> 1;
                case "segundo", "segunda" -> 2;
                case "terceiro", "terceira" -> 3;
                case "quarto", "quarta" -> 4;
                case "quinto", "quinta" -> 5;
                default -> 6;
            };
        }
        var german = GERMAN_ORDINAL.matcher(withoutSetContext);
        if (german.find()) {
            if (german.group(2) != null) return Integer.valueOf(german.group(2));
            return switch (german.group(1)) {
                case "erste", "ersten", "erster", "erstes" -> 1;
                case "zweite", "zweiten", "zweiter", "zweites" -> 2;
                case "dritte", "dritten", "dritter", "drittes" -> 3;
                case "vierte", "vierten", "vierter", "viertes" -> 4;
                case "funfte", "funften", "funfter", "funftes", "fuenfte", "fuenften", "fuenfter", "fuenftes" -> 5;
                default -> 6;
            };
        }
        var italian = ITALIAN_ORDINAL.matcher(withoutSetContext);
        if (italian.find()) {
            if (italian.group(2) != null) return Integer.valueOf(italian.group(2));
            return switch (italian.group(1)) {
                case "primo", "prima" -> 1;
                case "secondo", "seconda" -> 2;
                case "terzo", "terza" -> 3;
                case "quarto", "quarta" -> 4;
                case "quinto", "quinta" -> 5;
                default -> 6;
            };
        }
        var french=Pattern.compile("\\b(?:le\\s+(premier|deuxieme|second|troisieme|quatrieme|cinquieme|sixieme)(?:\\s+forfait)?"
                + "|(?:forfait|option)\\s*(?:numero\\s*)?([1-6]))\\b(?!\\s*(?:jours?|semaines?|mois|go|mo|eur)\\b)").matcher(normalized);
        if (french.find()) {
            if (french.group(2) != null) return Integer.valueOf(french.group(2));
            return switch (french.group(1)) {
                case "premier" -> 1;
                case "deuxieme", "second" -> 2;
                case "troisieme" -> 3;
                case "quatrieme" -> 4;
                case "cinquieme" -> 5;
                default -> 6;
            };
        }
        var japanese=Pattern.compile("(?<![0-9])([1-9]\\d?|一|二|三|四|五|六)\\s*(?:番目|つ目|個目)").matcher(normalized);
        if(japanese.find())return ProductQuantities.number(japanese.group(1));
        var korean=Pattern.compile("(?<![\\p{IsHangul}\\d])(?:제\\s*)?([1-9]\\d?|첫|두|둘|세|셋|네|넷|다섯|여섯|일곱|여덟|아홉|열)\\s*(?:번째|번)(?![0-9])").matcher(normalized);
        if(korean.find())return ProductQuantities.number(korean.group(1));
        var match=ORDINAL.matcher(normalized);
        if(!match.find())return null;
        if(Pattern.compile("^\\s*(?:days?\\b|ngay\\b|tuan\\b|thang\\b|nguoi\\b|esims?\\b|sims?\\b|k\\b|vnd\\b|usd\\b|eur\\b|jpy\\b|krw\\b|dong\\b|天|日|gb\\b|mb\\b)").matcher(normalized.substring(match.end())).find())return null;
        String value=null;for(int i=1;i<=6;i++)if(match.group(i)!=null)value=match.group(i);
        if(value==null)return null;
        return parseOrdinalToken(value);
    }

    private static Integer parseOrdinalToken(String value) {
        return switch(value){case "first","nhat","dau"->1;case "second"->2;case "third"->3;case "fourth","tu"->4;case "fifth"->5;case "sixth"->6;default->ProductQuantities.number(value.replaceFirst("(?:st|nd|rd|th)$",""));};
    }

    /** Extracts all distinct 1-based ordinals in order of appearance (for multi-option comparison queries). */
    public static List<Integer> ordinals(String text) {
        if (text == null || text.isBlank()) return List.of();
        String normalized = ProductCatalogService.normalize(text);
        String withoutSetContext = SET_MEMBERSHIP_PLURAL.matcher(normalized).replaceAll(" ");
        if (PLURAL_CHOICE.matcher(withoutSetContext).find()) return List.of();
        Set<Integer> result = new LinkedHashSet<>();
        var match = ORDINAL.matcher(normalized);
        while (match.find()) {
            if (Pattern.compile("^\\s*(?:days?\\b|ngay\\b|tuan\\b|thang\\b|nguoi\\b|esims?\\b|sims?\\b|k\\b|vnd\\b|usd\\b|eur\\b|jpy\\b|krw\\b|dong\\b|天|日|gb\\b|mb\\b)")
                    .matcher(normalized.substring(match.end())).find()) {
                continue;
            }
            String value = null;
            for (int i = 1; i <= 6; i++) {
                if (match.group(i) != null) { value = match.group(i); break; }
            }
            if (value != null) {
                Integer parsed = parseOrdinalToken(value);
                if (parsed != null && parsed >= 1 && parsed <= 6) result.add(parsed);
            }
        }
        var enPair = Pattern.compile("\\b(first|second|third|fourth|fifth|sixth|\\d{1,2}(?:st|nd|rd|th))\\b(?=\\s+(?:and|or|vs\\.?|to|with|option|plan|package|one)\\b)").matcher(normalized);
        while (enPair.find()) {
            Integer parsed = parseOrdinalToken(enPair.group(1));
            if (parsed != null && parsed >= 1 && parsed <= 6) result.add(parsed);
        }
        var japanese = Pattern.compile("(?<![0-9])([1-9]\\d?|一|二|三|四|五|六)\\s*(?:番目|つ目|個目)").matcher(normalized);
        while (japanese.find()) {
            Integer parsed = ProductQuantities.number(japanese.group(1));
            if (parsed != null && parsed >= 1 && parsed <= 6) result.add(parsed);
        }
        var korean = Pattern.compile("(?<![\\p{IsHangul}\\d])(?:제\\s*)?([1-9]\\d?|첫|두|둘|세|셋|네|넷|다섯|여섯)\\s*(?:번째|번)(?![0-9])").matcher(normalized);
        while (korean.find()) {
            Integer parsed = ProductQuantities.number(korean.group(1));
            if (parsed != null && parsed >= 1 && parsed <= 6) result.add(parsed);
        }
        if (result.isEmpty()) {
            Integer single = ordinal(text);
            if (single != null && single >= 1 && single <= 6) result.add(single);
        }
        return List.copyOf(result);
    }

    private static final Pattern EXPLICIT_ASSISTANT_SKU = Pattern.compile(
            "(?<![A-Za-z0-9-])(?:(?i:SKU\\s*[:=]?\\s*)?(BLU-ESIM-[A-Za-z0-9 ._-]{1,140}-[a-f0-9]{8})|(?i:SKU\\s*[:=]?\\s*)([A-Za-z0-9][A-Za-z0-9_-]{1,159})|((?=[A-Za-z0-9-]*[A-Za-z])(?=[A-Za-z0-9-]*\\d)[A-Za-z0-9]{1,16}(?:-[A-Za-z0-9]{1,32}){1,6}))(?![A-Za-z0-9-])");
    private static final Pattern NETWORK_PAIR_TOKEN = Pattern.compile("(?i)^[2-5]G(?:-[2-5]G)+$");

    /**
     * Extracts displayed SKUs from an assistant reply, supporting both strict deterministic list templates
     * and conversational assistant replies that name explicit SKUs (including known session SKUs).
     */
    public static List<String> extractDisplayedSkus(String content, List<String> knownDisplayed) {
        List<String> strict = displayedSkus(content);
        if (!strict.isEmpty() || content == null || content.isBlank()) {
            return strict;
        }
        record SkuHit(int pos, String sku) { }
        List<SkuHit> hits = new ArrayList<>();
        Set<String> seenUpper = new HashSet<>();
        if (knownDisplayed != null) {
            for (String known : knownDisplayed) {
                if (known == null || known.isBlank()) continue;
                var m = Pattern.compile("(?i)(?<![A-Za-z0-9-])" + Pattern.quote(known) + "(?![A-Za-z0-9-])").matcher(content);
                if (m.find() && seenUpper.add(known.toUpperCase(Locale.ROOT))) {
                    hits.add(new SkuHit(m.start(), known));
                }
            }
        }
        var explicit = EXPLICIT_ASSISTANT_SKU.matcher(content);
        while (explicit.find()) {
            String code = explicit.group(1) != null ? explicit.group(1)
                    : (explicit.group(2) != null ? explicit.group(2) : explicit.group(3));
            if (code == null || code.isBlank() || NETWORK_PAIR_TOKEN.matcher(code).matches()) continue;
            if (seenUpper.add(code.toUpperCase(Locale.ROOT))) {
                hits.add(new SkuHit(explicit.start(), code));
            }
        }
        hits.sort(Comparator.comparingInt(SkuHit::pos));
        return hits.stream().map(SkuHit::sku).limit(6).toList();
    }
    public static List<String> displayedSkus(String content) {
        if (content == null || content.isBlank()) return List.of();
        String normalized=ProductCatalogService.normalize(content);
        boolean listHeader = normalized.contains("plans in the synchronized catalogue")
                || normalized.contains("cac goi trong ban danh muc da dong bo")
                || content.contains("已同步目录中的套餐")
                || normalized.contains("동기화된 상품 목록")
                || normalized.contains("同期済みの商品一覧")
                || normalized.contains("forfaits du catalogue synchronise")
                || com.blueai.rag.chat.service.ReplyLanguages.spanishEnabled() && normalized.contains("planes del catalogo sincronizado")
                || com.blueai.rag.chat.service.ReplyLanguages.portugueseEnabled() && normalized.contains("planos do catalogo sincronizado")
                || com.blueai.rag.chat.service.ReplyLanguages.germanEnabled() && normalized.contains("tarife aus dem synchronisierten katalog")
                || com.blueai.rag.chat.service.ReplyLanguages.italianEnabled() && normalized.contains("piani dal catalogo sincronizzato")
                || com.blueai.rag.chat.service.ReplyLanguages.russianEnabled() && normalized.contains("пакеты из синхронизированного каталога")
                || com.blueai.rag.chat.service.ReplyLanguages.thaiEnabled() && normalized.contains("แพ็กเกจจากแค็ตตาล็อกที่ซิงค์แล้ว")
                || com.blueai.rag.chat.service.ReplyLanguages.hindiEnabled() && normalized.contains("सिंक किए गए कैटलॉग के प्लान")
                || com.blueai.rag.chat.service.ReplyLanguages.laoEnabled() && normalized.contains("ແພັກເກັດຈາກແຄັດຕາລັອກທີ່ຊິງຄ໌ແລ້ວ")
                || com.blueai.rag.chat.service.ReplyLanguages.khmerEnabled() && normalized.contains("កញ្ចប់ពីកាតាឡុកដែលបានធ្វើសមកាលកម្ម")
                || com.blueai.rag.chat.service.ReplyLanguages.arabicEnabled() && normalized.contains("الباقات المتوفرة في الكتالوج المتزامن")
                || com.blueai.rag.chat.service.ReplyLanguages.traditionalChineseEnabled()
                && (content.contains("已同步目錄中的方案") || content.contains("已同步目錄中的 eSIM 方案") || content.contains("已同步目錄中的套餐"));
        boolean orderHeader = normalized.contains("you have selected the following esim plan from the synchronized catalogue")
                || normalized.contains("ban da chon goi esim sau tu ban danh muc da dong bo")
                || content.contains("已同步目录中的eSIM套餐")
                || normalized.contains("동기화된 상품 목록에서 다음 esim 요금제를 선택하셨습니다")
                || normalized.contains("同期済みの商品一覧から以下のesimプランを選択しました")
                || normalized.contains("vous avez selectionne le forfait esim suivant dans le catalogue synchronise")
                || com.blueai.rag.chat.service.ReplyLanguages.spanishEnabled() && normalized.contains("ha seleccionado el siguiente plan esim del catalogo sincronizado")
                || com.blueai.rag.chat.service.ReplyLanguages.portugueseEnabled() && normalized.contains("selecionou o seguinte plano esim do catalogo sincronizado")
                || com.blueai.rag.chat.service.ReplyLanguages.germanEnabled() && normalized.contains("sie haben folgenden esim-tarif aus dem synchronisierten katalog ausgewahlt")
                || com.blueai.rag.chat.service.ReplyLanguages.italianEnabled() && normalized.contains("ha selezionato il seguente piano esim dal catalogo sincronizzato")
                || com.blueai.rag.chat.service.ReplyLanguages.russianEnabled() && normalized.contains("вы выбрали следующий пакет esim из синхронизированного каталога")
                || com.blueai.rag.chat.service.ReplyLanguages.thaiEnabled() && normalized.contains("คุณเลือกแพ็กเกจ esim ต่อไปนี้")
                || com.blueai.rag.chat.service.ReplyLanguages.hindiEnabled() && normalized.contains("आपने सिंक किए गए कैटलॉग से निम्नलिखित esim प्लान चुना है")
                || com.blueai.rag.chat.service.ReplyLanguages.laoEnabled() && normalized.contains("ທ່ານເລືອກແພັກເກັດ esim ຕໍ່ໄປນີ້ຈາກແຄັດຕາລັອກທີ່ຊິງຄ໌ແລ້ວ")
                || com.blueai.rag.chat.service.ReplyLanguages.khmerEnabled() && normalized.contains("លោកអ្នកបានជ្រើសរើសកញ្ចប់ esim ខាងក្រោមពីកាតាឡុកដែលបានធ្វើសមកាលកម្ម")
                || com.blueai.rag.chat.service.ReplyLanguages.arabicEnabled() && normalized.contains("لقد اخترت باقة esim التالية من الكتالوج المتزامن")
                || com.blueai.rag.chat.service.ReplyLanguages.traditionalChineseEnabled()
                && (content.contains("已同步目錄中的 eSIM 方案") || content.contains("已同步目錄中的方案") || content.contains("已同步目錄中的套餐"));
        if (!listHeader && !orderHeader) return List.of();
        var rows=LIST_ITEM.matcher(content);List<String> skus=new ArrayList<>();
        while(rows.find()&&skus.size()<6)skus.add(rows.group(1));
        return List.copyOf(skus);
    }
}
