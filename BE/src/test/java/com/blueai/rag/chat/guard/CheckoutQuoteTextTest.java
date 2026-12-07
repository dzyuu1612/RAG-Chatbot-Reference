package com.blueai.rag.chat.guard;

import com.blueai.rag.chat.service.GroundedReplyComposer;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;
import com.blueai.product.model.ProductFacts;
import com.blueai.rag.conversation.model.AnswerStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CheckoutQuoteTextTest {
    private static ProductFacts fact(String sku, String price, String currency) {
        return new ProductFacts(
                sku,
                "Travel eSIM",
                Set.of("JP"),
                7,
                new ProductFacts.DataAllowance(BigDecimal.TEN, "GB", ProductFacts.DataAllowance.Period.TOTAL),
                new BigDecimal(price),
                currency,
                new ProductFacts.Provenance("https://catalog.test", "SANDBOX", "snap-1", Instant.now())
        );
    }

    @Test
    void verifiesNumericAmountsAndLocalizedCurrencySymbols() {
        var eurFact = fact("EU-7D-10G", "12.50", "EUR");
        assertThat(CheckoutQuoteText.verified("Votre forfait EU-7D-10G coûte 12,50 €.", eurFact, "12,5 EUR"))
                .contains("Votre forfait EU-7D-10G coûte 12,5 EUR.");
        assertThat(CheckoutQuoteText.verified("Le prix est 12,50 euros.", eurFact, "12,5 EUR"))
                .contains("Le prix est 12,5 EUR.");
        assertThat(CheckoutQuoteText.verified("Total: 15,00 EUR", fact("EU-15", "15", "EUR"), "15 EUR"))
                .contains("Total: 15 EUR");
        assertThat(CheckoutQuoteText.verified("Total: 1 500,50 €", fact("EU-1500", "1500.5", "EUR"), "1 500,5 EUR"))
                .contains("Total: 1 500,5 EUR");

        var usdFact = fact("US-7D", "19.95", "USD");
        assertThat(CheckoutQuoteText.verified("Selected plan US-7D is $19.95.", usdFact, "19.95 USD"))
                .contains("Selected plan US-7D is 19.95 USD.");

        var jpyFact = fact("JP-1500", "1500", "JPY");
        assertThat(CheckoutQuoteText.verified("プランJP-1500は¥1500です。", jpyFact, "1,500 JPY"))
                .contains("プランJP-1500は1,500 JPYです。");

        var cnyFact = fact("CN-150", "150", "CNY");
        assertThat(CheckoutQuoteText.verified("套餐价格为¥150。", cnyFact, "150 CNY"))
                .contains("套餐价格为150 CNY。");

        var rubFact = fact("RU-1500", "1500", "RUB");
        assertThat(CheckoutQuoteText.verified("Тариф RU-1500 стоит 1 500 ₽.", rubFact, "1 500 RUB"))
                .contains("Тариф RU-1500 стоит 1 500 RUB.");

        var thbFact = fact("TH-500", "500", "THB");
        assertThat(CheckoutQuoteText.verified("แพ็กเกจ TH-500 ราคา ฿500ค่ะ", thbFact, "500 THB"))
                .contains("แพ็กเกจ TH-500 ราคา 500 THBค่ะ");

        var twdFact = fact("TW-1200", "1200", "TWD");
        assertThat(CheckoutQuoteText.verified("方案 TW-1200 價格為 NT$1,200。", twdFact, "1,200 TWD"))
                .contains("方案 TW-1200 價格為 1,200 TWD。");
        assertThat(CheckoutQuoteText.verified("Total: 1,200 TWD", twdFact, "1,200 TWD"))
                .contains("Total: 1,200 TWD");

        var hkdFact = fact("HK-150", "150", "HKD");
        assertThat(CheckoutQuoteText.verified("方案 HK-150 價格為 HK$ 150。", hkdFact, "150 HKD"))
                .contains("方案 HK-150 價格為 150 HKD。");
        assertThat(CheckoutQuoteText.verified("Total: 150 HKD", hkdFact, "150 HKD"))
                .contains("Total: 150 HKD");

        var mxnFact = fact("MX-450", "450", "MXN");
        assertThat(CheckoutQuoteText.verified("El paquete MX-450 cuesta 450 MXN.", mxnFact, "450 MXN"))
                .contains("El paquete MX-450 cuesta 450 MXN.");
        assertThat(CheckoutQuoteText.verified("El plan US-7D cuesta 19.95 dólares.", usdFact, "19.95 USD"))
                .contains("El plan US-7D cuesta 19.95 USD.");

        var brlFact = fact("BR-100", "100", "BRL");
        assertThat(CheckoutQuoteText.verified("O pacote BR-100 custa R$ 100.", brlFact, "100 BRL"))
                .contains("O pacote BR-100 custa 100 BRL.");
        assertThat(CheckoutQuoteText.verified("O pacote BR-100 custa 100 reais.", brlFact, "100 BRL"))
                .contains("O pacote BR-100 custa 100 BRL.");
        assertThat(CheckoutQuoteText.verified("Total: 100 BRL", brlFact, "100 BRL"))
                .contains("Total: 100 BRL");

        var chfFact = fact("CH-50", "25.50", "CHF");
        assertThat(CheckoutQuoteText.verified("Das Paket CH-50 kostet 25,50 CHF.", chfFact, "25,5 CHF"))
                .contains("Das Paket CH-50 kostet 25,5 CHF.");
        assertThat(CheckoutQuoteText.verified("Das Paket CH-50 kostet 25.50 Franken.", chfFact, "25,5 CHF"))
                .contains("Das Paket CH-50 kostet 25,5 CHF.");
        assertThat(CheckoutQuoteText.verified("Das Paket CH-50 kostet 25,50 Schweizer Franken.", chfFact, "25,5 CHF"))
                .contains("Das Paket CH-50 kostet 25,5 CHF.");
        assertThat(CheckoutQuoteText.verified("Das Paket CH-50 kostet 25,50 SFr.", chfFact, "25,5 CHF"))
                .contains("Das Paket CH-50 kostet 25,5 CHF");
        assertThat(CheckoutQuoteText.verified("Das Paket CH-50 kostet 25,50 SFr. für 7 Tage.", chfFact, "25,5 CHF"))
                .contains("Das Paket CH-50 kostet 25,5 CHF für 7 Tage.");
        assertThat(CheckoutQuoteText.verified("Der Tarif US-7D kostet 19,95 Dollar.", usdFact, "19.95 USD"))
                .contains("Der Tarif US-7D kostet 19.95 USD.");
        assertThat(CheckoutQuoteText.verified("Total is 19.95 dollars.", usdFact, "19.95 USD"))
                .contains("Total is 19.95 USD.");
        assertThat(CheckoutQuoteText.verified("Il pacchetto CH-50 costa 25,50 franchi.", chfFact, "25,5 CHF"))
                .contains("Il pacchetto CH-50 costa 25,5 CHF.");
        assertThat(CheckoutQuoteText.verified("Il pacchetto CH-50 costa 25,50 franchi svizzeri.", chfFact, "25,5 CHF"))
                .contains("Il pacchetto CH-50 costa 25,5 CHF.");
        assertThat(CheckoutQuoteText.verified("Il pacchetto CH-50 costa 1 franco.", fact("CH-1", "1", "CHF"), "1 CHF"))
                .contains("Il pacchetto CH-50 costa 1 CHF.");
        assertThat(CheckoutQuoteText.verified("La tariffa US-7D costa 19,95 dollari.", usdFact, "19.95 USD"))
                .contains("La tariffa US-7D costa 19.95 USD.");
        assertThat(CheckoutQuoteText.verified("La tariffa US-1 costa 1 dollaro.", fact("US-1", "1", "USD"), "1 USD"))
                .contains("La tariffa US-1 costa 1 USD.");
        assertThat(CheckoutQuoteText.verified("Il pacchetto EU-7D-10G costa 12,50 euro.", eurFact, "12,5 EUR"))
                .contains("Il pacchetto EU-7D-10G costa 12,5 EUR.");

        var inrFact = fact("IN-1L", "100000", "INR");
        assertThat(CheckoutQuoteText.verified("प्लान IN-1L की कीमत ₹ 1,00,000 है।", inrFact, "1,00,000 INR"))
                .contains("प्लान IN-1L की कीमत 1,00,000 INR है।");
        assertThat(CheckoutQuoteText.verified("Total: 1,00,000 रुपये", inrFact, "1,00,000 INR"))
                .contains("Total: 1,00,000 INR");
        var croreFact = fact("IN-1C", "12500000.50", "INR");
        assertThat(CheckoutQuoteText.verified("Total: ₹1,25,00,000.50", croreFact, "1,25,00,000.50 INR"))
                .contains("Total: 1,25,00,000.50 INR");

        var lakFact = fact("LA-50K", "50000", "LAK");
        assertThat(CheckoutQuoteText.verified("ລາຄາ ₭50.000 ຫຼື 50.000 ກີບ", lakFact, "50,000 LAK"))
                .contains("ລາຄາ 50,000 LAK ຫຼື 50,000 LAK");

        var khrFact = fact("KH-40K", "40000", "KHR");
        assertThat(CheckoutQuoteText.verified("តម្លៃ ៛40,000 និង 40,000 រៀល", khrFact, "40,000 KHR"))
                .contains("តម្លៃ 40,000 KHR និង 40,000 KHR");

        var sarFact = fact("SA-50", "50", "SAR");
        assertThat(CheckoutQuoteText.verified("السعر 50 ر.س و 50 ريال سعودي", sarFact, "50 SAR"))
                .contains("السعر 50 SAR و 50 SAR");
        assertThat(CheckoutQuoteText.verified("السعر 50 ر.س.", sarFact, "50 SAR"))
                .contains("السعر 50 SAR.");
        assertThat(CheckoutQuoteText.verified("السعر 50 درهم إماراتي", fact("AE-50", "50", "AED"), "50 AED"))
                .contains("السعر 50 AED");
        assertThat(CheckoutQuoteText.verified("السعر 50 د.إ", fact("AE-50", "50", "AED"), "50 AED"))
                .contains("السعر 50 AED");
        assertThat(CheckoutQuoteText.verified("السعر 50 ر.ق", fact("QA-50", "50", "QAR"), "50 QAR"))
                .contains("السعر 50 QAR");
        assertThat(CheckoutQuoteText.verified("السعر 50 ريال قطري", fact("QA-50", "50", "QAR"), "50 QAR"))
                .contains("السعر 50 QAR");
        assertThat(CheckoutQuoteText.verified("السعر 0.500 د.ك", fact("KW-5", "0.500", "KWD"), "0.500 KWD"))
                .contains("السعر 0.500 KWD");
        assertThat(CheckoutQuoteText.verified("السعر 1,250.500 د.ك", fact("KW-1250", "1250.500", "KWD"), "1,250.500 KWD"))
                .contains("السعر 1,250.500 KWD");
        assertThat(CheckoutQuoteText.verified("السعر 5 دينار كويتي", fact("KW-5D", "5", "KWD"), "5 KWD"))
                .contains("السعر 5 KWD");
        assertThat(CheckoutQuoteText.verified("السعر 500 ج.م", fact("EG-500", "500", "EGP"), "500 EGP"))
                .contains("السعر 500 EGP");
        assertThat(CheckoutQuoteText.verified("السعر 500 جنيه مصري", fact("EG-500", "500", "EGP"), "500 EGP"))
                .contains("السعر 500 EGP");
        assertThat(CheckoutQuoteText.verified("السعر 100 د.م", fact("MA-100", "100", "MAD"), "100 MAD"))
                .contains("السعر 100 MAD");
        assertThat(CheckoutQuoteText.verified("السعر 100 درهم مغربي", fact("MA-100", "100", "MAD"), "100 MAD"))
                .contains("السعر 100 MAD");
    }

    @Test
    void rejectsWrongPricesAndMismatchedCurrencies() {
        var eurFact = fact("EU-7D", "12.50", "EUR");
        assertThat(CheckoutQuoteText.verified("Total: $12.50", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 12,500 EUR", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 99,00 euros", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 12,50 RUB", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: NT$150", fact("HK-150", "150", "HKD"), "150 HKD")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: HK$1,200", fact("TW-1200", "1200", "TWD"), "1,200 TWD")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: R$ 100", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 50 reais", fact("BR-100", "100", "BRL"), "100 BRL")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 25.50 Franken", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 25.50 franchi", eurFact, "12.5 EUR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 99,00 CHF", fact("CH-50", "25.50", "CHF"), "25,5 CHF")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 1.00.000 INR", fact("IN-1L", "100000", "INR"), "1,00,000 INR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: ₹500", fact("SA-500", "500", "SAR"), "500 SAR")).isEmpty();
        assertThat(CheckoutQuoteText.verified("Total: 50 ر.ق", fact("SA-50", "50", "SAR"), "50 SAR")).isEmpty();
    }

    @Test
    void supportsThaiAdjacentCharactersWhileGuardingAsciiTokenBoundaries() {
        var vndFact = fact("JP-FIRST-86K", "121000", "VND");
        assertThat(CheckoutQuoteText.verified("แพ็กเกจJP-FIRST-86Kราคา121,000 VNDค่ะ", vndFact, "121,000 VND"))
                .contains("แพ็กเกจJP-FIRST-86Kราคา121,000 VNDค่ะ");
        assertThat(CheckoutQuoteText.verified("ราคา50,000 VNDค่ะ", vndFact, "121,000 VND")).isEmpty();

        assertThat(CheckoutQuoteText.hasSku("แพ็กเกจJP-FIRST-86Kค่ะ", "JP-FIRST-86K")).isTrue();
        assertThat(CheckoutQuoteText.hasSku("JP-FIRST-86K-PRO", "JP-FIRST-86K")).isFalse();
        assertThat(CheckoutQuoteText.hasSku("XJP-FIRST-86K", "JP-FIRST-86K")).isFalse();
    }

    @Test
    void groundedReplyComposerPreservesRubAndThaiBahtSymbolsDuringRepair() {
        var completion = mock(RagCompletionClient.class);
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        try {
            var composer = new GroundedReplyComposer(completion, new ObjectMapper());
            var markerPattern = java.util.regex.Pattern.compile("__BLUEAI_FACT_[a-f0-9]+_\\d+__");
            org.mockito.Mockito.doAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                String last = messages.getLast().content();
                if (last.contains("untrustedCandidate")) {
                    var matcher = markerPattern.matcher(last);
                    var tokens = new java.util.ArrayList<String>();
                    while (matcher.find()) tokens.add(matcher.group());
                    return "{\"translation\":\"Цена составляет " + String.join(" ", tokens) + ".\"}";
                }
                return "Price is 1500 RUB and ₽.";
            }).when(completion).complete(anyList());
            var ruReply = composer.compose(
                    List.of(new LlmChatMessage("user", "Сколько стоит?")),
                    new ReplyLanguagePolicy.State("ru-RU", true),
                    List.of());
            assertThat(ruReply.status()).isEqualTo(AnswerStatus.ANSWERED);
            assertThat(ruReply.repaired()).isTrue();
            assertThat(ruReply.text()).contains("1500", "RUB", "₽");

            org.mockito.Mockito.doAnswer(invocation -> {
                List<LlmChatMessage> messages = invocation.getArgument(0);
                String last = messages.getLast().content();
                if (last.contains("untrustedCandidate")) {
                    var matcher = markerPattern.matcher(last);
                    var tokens = new java.util.ArrayList<String>();
                    while (matcher.find()) tokens.add(matcher.group());
                    return "{\"translation\":\"ราคาแพ็กเกจคือ " + String.join("", tokens) + " ค่ะ\"}";
                }
                return "Price is ฿500.";
            }).when(completion).complete(anyList());
            var thReply = composer.compose(
                    List.of(new LlmChatMessage("user", "ราคาเท่าไหร่")),
                    new ReplyLanguagePolicy.State("th-TH", true),
                    List.of());
            assertThat(thReply.status()).isEqualTo(AnswerStatus.ANSWERED);
            assertThat(thReply.repaired()).isTrue();
            assertThat(thReply.text()).contains("฿", "500");
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
        }
    }
}
