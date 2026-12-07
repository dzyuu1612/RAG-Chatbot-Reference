package com.blueai.rag.chat.guard;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Narrow semantic guard: roaming and data-line switching are distinct controls, not alternatives.
 * See Apple support 109317 and 109037. This is not a general factual verifier. */
public final class NetworkControlAdvice {
    private NetworkControlAdvice() { }
    private record Terms(Pattern roaming, Pattern switching, Pattern alternative, Pattern enabled, Pattern caution) {
        public Terms(String roaming,String switching,String alternative,String enabled,String caution) {
            this(Pattern.compile(roaming),Pattern.compile(switching),Pattern.compile("(?:"+alternative+")|\\bor\\b|\\bhoặc\\b|\\bhay\\b|または|もしくは|或者|또는|혹은"),Pattern.compile(enabled),Pattern.compile(caution));
        }
    }
    private static final List<Terms> LANGUAGES=List.of(
            new Terms("データローミング", "(?:モバイル|セルラー)データ通信の切り替え", "または|もしくは|あるいは", "許可|有効|オン", "別の設定|異なる|代わりにはなりません|同じではありません|しないで"),
            new Terms("data roaming", "(?:allow )?(?:cellular|mobile) data switching", "\\bor\\b", "\\benable\\b|turn on|\\ballow\\b", "\\bnot\\b|different|distinct|separate|do not"),
            new Terms("chuyển vùng dữ liệu", "(?:cho phép )?chuyển đổi dữ liệu di động", "hoặc|hay", "bật|cho phép", "không|khác nhau|riêng biệt"),
            new Terms("数据漫游|數據漫遊", "(?:允许|允許)?(?:切换|切換)(?:蜂窝|蜂窩|移动|行動|流動)(?:数据|數據)|(?:蜂窝|蜂窩|移动|行動|流動)(?:数据|數據)(?:切换|切換)", "或者|或是|或", "开启|開啟|打开|打開|允许|允許|啟用|启用", "不是|不同|不能替代|不应|不應|不能互相替代|別的設定|不同的設定"),
            new Terms("데이터\\s*로밍", "(?:셀룰러|모바일)\\s*데이터\\s*전환", "또는|혹은", "켜|활성|허용", "다른|별개|않|아닙|마세요"),
            new Terms("itinerancia de datos|roaming de datos", "(?:permitir )?(?:el )?cambio de datos m[oó]viles", "\\bo\\b", "\\b(?:activar|activa|active|habilitar|habilita|habilite|permitir|permite|permita|encender|enciende)\\b", "\\bno\\b|diferente|distint[oa]|separad[oa]|no son intercambiables|no activar|no son lo mismo"),
            new Terms("roaming de dados", "(?:permitir )?(?:a )?(?:altern[aâ]ncia|comuta[cç][aã]o|troca) de dados m[oó]veis", "\\bou\\b", "\\b(?:ativar|ativa|ative|habilitar|habilita|habilite|permitir|permite|permita|ligar|liga|ligue)\\b", "\\bn[aã]o\\b|diferente|distint[oa]|separad[oa]|n[aã]o s[aã]o intercambi[aá]veis|n[aã]o ativar|n[aã]o s[aã]o o mesmo"),
            new Terms("datenroaming", "(?:wechseln mobiler daten(?: erlauben)?|mobile daten(?: wechseln)?)", "\\boder\\b|\\bbeziehungsweise\\b|\\bbzw\\b", "\\b(?:aktivieren|aktiviere|einschalten|schalten|erlauben|erlaube|zulassen)\\b", "\\bnicht\\b|anders|unterschied|unterscheid|verschieden|getrennt|separat|eigenst[aä]ndig|andere einstellung|kein ersatz|nicht austauschbar"),
            new Terms("roaming dati", "(?:consenti (?:la )?)?commutazione(?: dei)? dati cellulare", "\\bo\\b|\\boppure\\b", "\\b(?:attiva|attivi|attivare|abilita|abiliti|abilitare|consenti|consenta|consentire|accendi|accenda|accendere)\\b", "\\bnon\\b|divers[oaie]|distint[oaie]|separat[oaie]|non sono intercambiabili|non attivare|non sono la stessa cosa|altra impostazione|altro settaggio"),
            new Terms("डेटा रोमिंग", "(?:मोबाइल|सेल्युलर)\\s*डेटा\\s*स्विचिंग(?:\\s*की\\s*अनुमति\\s*दें)?", "या|अथवा", "चालू\\s*करें|ऑन\\s*करें|सक्षम\\s*करें|अनुमति\\s*दें", "नहीं|अलग|पृथक|भिन्न|बदले\\s*में\\s*नहीं|एक\\s*ही\\s*नहीं|मत\\s*करें"),
            new Terms("ໂຣມມິງຂໍ້ມູນ", "(?:ອະນຸຍາດ(?:ການ)?)?ສະຫຼັບຂໍ້ມູນ(?:ເຊລລູລາ|ມືຖື)", "ຫຼື|ຫລື", "ເປີດ(?:ໃຊ້)?|ອະນຸຍາດ", "ບໍ່ແມ່ນ|ຕ່າງກັນ|ແຍກກັນ|ບໍ່ສາມາດໃຊ້ແທນ|ຢ່າເປີດ|ຄົນລະອັນ"),
            new Terms("រ៉ូមីងទិន្នន័យ", "(?:អនុញ្ញាតឱ្យ)?ប្តូរទិន្នន័យ(?:ចល័ត|ទូរសព្ទ)", "ឬ", "បើក|អនុញ្ញាត", "មិនមែន|ផ្សេងគ្នា|ដាច់ដោយឡែក|មិនអាចជំនួស|កុំបើក"),
            new Terms("تجوال البيانات", "(?:السماح )?بتبديل البيانات الخلوية|تبديل البيانات الخلوية", "(?<![\\p{L}\\p{M}])(?:أو|او)(?![\\p{L}\\p{M}])", "تفعيل|فعّل|فعل|تشغيل|شغّل|شغل|السماح|اسمح", "ليس|ليست|مختلف|مختلفة|منفصل|منفصلة|لا تفعّل|لا تفعل|لا تشغّل|لا تشغل|لا تسمح|بديلاً|بديلا|غير متبادل"));

    public static boolean conflatesControls(String text) {
        String value=Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[*_`\"「」“”]", "");
        for(String sentence:value.split("[。.!?।॥។៕؟\\n]+"))for(Terms terms:LANGUAGES) {
            var roaming=terms.roaming.matcher(sentence);var switching=terms.switching.matcher(sentence);
            if(!roaming.find()||!switching.find()||!terms.enabled.matcher(sentence).find()||terms.caution.matcher(sentence).find())continue;
            int start=Math.min(roaming.end(),switching.end()),end=Math.max(roaming.start(),switching.start());
            if(start<=end && end-start<=160 && terms.alternative.matcher(sentence.substring(start,end)).find())return true;
        }
        return false;
    }
}
