package com.blueai.rag.chat.locale;

import com.blueai.rag.chat.locale.languages.ArabicLanguage;
import com.blueai.rag.chat.locale.languages.HindiLanguage;
import com.blueai.rag.chat.locale.languages.KhmerLanguage;
import com.blueai.rag.chat.locale.languages.LaoLanguage;
import com.blueai.rag.chat.guard.ProtectedFacts;
import com.blueai.rag.chat.locale.languages.RussianLanguage;
import com.blueai.rag.chat.locale.languages.ThaiLanguage;
import com.blueai.rag.chat.locale.languages.TraditionalChineseLanguage;
import java.util.*;
import java.util.regex.Pattern;

/** A bounded UI glossary, not a prose translator or factual verifier. */
public final class UiTerminology {
    private UiTerminology() { }
    private record Term(String key,String sourceLanguage) { }
    private static final Map<String,Term> KEYS;
    private static final Pattern ALIASES;
    private static final Pattern IDENTIFIERS=Pattern.compile("https?://[^\\s<>\"'`，。；！？、（）【】《》“”]+|(?<![\\p{IsLatin}\\p{N}_])[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)+(?![\\p{IsLatin}\\p{N}_])|[a-zA-Z][a-zA-Z0-9.-]*:\\d+");
    static {
        Map<String,Term> keys=new LinkedHashMap<>();
        aliases(keys,"settings",List.of("Cài đặt"),List.of("Settings"));
        aliases(keys,"cellular",List.of("Di động"),List.of("Cellular"));
        aliases(keys,"cellularData",List.of("Dữ liệu di động"),List.of("Cellular Data","Mobile Data"));
        aliases(keys,"cellularOptions",List.of("Tùy chọn dữ liệu di động"),List.of("Cellular Data Options","Mobile Data Options"));
        aliases(keys,"roaming",List.of("Chuyển vùng dữ liệu"),List.of("Data Roaming"));
        aliases(keys,"lineOn",List.of("Bật đường dây này","Đường dây này"),List.of("Turn on This Line"));
        aliases(keys,"dataSwitching",List.of("Cho phép chuyển đổi dữ liệu di động"),List.of("Allow Cellular Data Switching"));
        aliases(keys,"travelEsim",List.of("eSIM du lịch"),List.of("Travel eSIM"));
        aliases(keys,"airplane",List.of("Chế độ máy bay"),List.of("Airplane Mode"));
        aliases(keys,"addEsim",List.of("Thêm eSIM"),List.of("Add eSIM"));
        aliases(keys,"scanQr",List.of("Quét mã QR"),List.of("Scan QR Code"));
        aliases(keys,"connections",List.of("Kết nối"),List.of("Connections"));
        aliases(keys,"simManager",List.of("Quản lý SIM"),List.of("SIM Manager"));
        aliases(keys,"mobileNetworks",List.of("Các mạng di động"),List.of("Mobile Networks"));
        aliases(keys,"noService",List.of("Không có dịch vụ","Không có sóng"),List.of("No Service"));
        aliases(keys,"noSimRestrictions",List.of("Không giới hạn SIM"),List.of("No SIM restrictions"));
        aliases(keys,"carrierLock",List.of("Khóa nhà mạng","Khóa mạng"),List.of("Carrier Lock"));
        aliases(keys,"simLocked",List.of("SIM bị khóa"),List.of("SIM Locked"));
        aliases(keys,"general",List.of("Cài đặt chung"),List.of("General"));
        aliases(keys,"about",List.of("Giới thiệu"),List.of("About"));
        aliases(keys,"networkSelection",List.of("Lựa chọn mạng"),List.of("Network Selection"));
        aliases(keys,"resetNetwork",List.of("Đặt lại cài đặt mạng","Đặt lại mạng"),List.of("Reset Network Settings","Reset Network"));
        aliases(keys,"dualSim",List.of("SIM kép"),List.of("Dual SIM"));
        KEYS=Map.copyOf(keys);
        String alternatives=keys.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(java.util.stream.Collectors.joining("|"));
        ALIASES=Pattern.compile("(?<![\\p{IsLatin}\\p{N}_])(?:"+alternatives+")(?![\\p{IsLatin}\\p{N}_])",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    }
    private static void aliases(Map<String,Term> keys,String key,List<String> vietnamese,List<String> english) {
        for(String value:vietnamese)keys.put(value.toLowerCase(Locale.ROOT),new Term(key,"vi"));
        for(String value:english)keys.put(value.toLowerCase(Locale.ROOT),new Term(key,"en"));
    }
    public static String normalize(String text,ReplyLanguagePolicy.State language,List<String> authorizedTerms) {
        if(text==null||text.isBlank()||language==null)return text;
        List<String> protectedTerms=authorizedTerms==null?List.of():authorizedTerms.stream()
                .filter(Objects::nonNull).filter(x->!Set.of("eSIM","SIM","QR").contains(x)).toList();
        char[] protectedChars=ProtectedFacts.maskAuthorizedTerms(text,protectedTerms).toCharArray();
        var identifier=IDENTIFIERS.matcher(text);
        while(identifier.find())Arrays.fill(protectedChars,identifier.start(),identifier.end(),' ');
        String protectedText=new String(protectedChars);
        // Only clean up copied labels in already localized prose. Never turn an
        // otherwise foreign reply into target-language prose by injecting menu words.
        String outside=ALIASES.matcher(protectedText).replaceAll(" ");
        boolean localized=switch(language.code()) {
            case "ja-JP" -> outside.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HIRAGANA||Character.UnicodeScript.of(cp)==Character.UnicodeScript.KATAKANA);
            case "zh-CN" -> outside.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HAN);
            case "zh-TW" -> outside.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HAN)
                    && !TraditionalChineseLanguage.hasSimplifiedLeak(outside);
            case "ko-KR" -> outside.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HANGUL);
            case "fr-FR" -> LocalLanguageDetector.isFrench(outside);
            case "es-ES" -> LocalLanguageDetector.isSpanish(outside);
            case "pt-PT" -> LocalLanguageDetector.isPortuguese(outside);
            case "de-DE" -> LocalLanguageDetector.isGerman(outside);
            case "it-IT" -> ReplyLanguages.italianEnabled()
                    && (LocalLanguageDetector.isItalian(outside) || "it-IT".equals(ReplyLanguagePolicy.detect(outside)));
            case "ru-RU" -> RussianLanguage.isRussian(outside);
            case "th-TH" -> ThaiLanguage.hasScript(outside);
            case "hi-IN" -> HindiLanguage.hasScript(outside) && !HindiLanguage.isOtherDevanagariLanguage(outside);
            case "lo-LA" -> LaoLanguage.hasScript(outside) && !ThaiLanguage.hasScript(outside);
            case "km-KH" -> KhmerLanguage.hasScript(outside);
            case "ar-SA" -> ArabicLanguage.hasScript(outside) && !ArabicLanguage.isOtherArabicScriptLanguage(outside);
            case "vi","en" -> language.code().equals(LocalLanguageDetector.detect(outside));
            default -> false;
        };
        if(!localized)return text;
        ResourceBundle bundle;
        try {bundle=ResourceBundle.getBundle("com.blueai.rag.chat.ui_terms",Locale.forLanguageTag(language.code()),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT));}
        catch(MissingResourceException missing){return text;}
        // These acronyms occur unchanged in glossary targets. Longer authorized names,
        // identifiers, URLs and APNs remain protected, including names containing a label.
        var matcher=ALIASES.matcher(text);StringBuilder result=new StringBuilder();int cursor=0;
        while(matcher.find()) {
            if(matcher.start()<cursor)continue;
            result.append(text,cursor,matcher.start());int end=matcher.end();
            if(!protectedText.regionMatches(matcher.start(),text,matcher.start(),end-matcher.start())) {
                result.append(matcher.group());cursor=end;continue;
            }
            Term term=KEYS.get(matcher.group().toLowerCase(Locale.ROOT));
            String key=term.key();String target=bundle.getString(key);
            // Remove an identical or same-key parenthetical repetition (e.g., "Cài đặt (Settings)").
            String parentheticalOptions=duplicateOptions(key,target);
            var duplicate=Pattern.compile("^\\h*(?:\\(\\h*(?:"+parentheticalOptions+")\\h*\\)|（\\h*(?:"+parentheticalOptions+")\\h*）)",
                    Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE).matcher(text.substring(end));
            if(duplicate.find()&&protectedText.regionMatches(end,text,end,duplicate.end()))end+=duplicate.end();
            if(language.code().equals(term.sourceLanguage())){result.append(matcher.group());cursor=end;continue;}
            boolean delimited=matcher.start()>0&&"(（「\"`“".indexOf(text.charAt(matcher.start()-1))>=0;
            result.append("ja-JP".equals(language.code())&&"lineOn".equals(key)&&!delimited?"「"+target+"」":target);cursor=end;
        }
        String normalized=result.append(text,cursor,text.length()).toString();
        return stripDuplicateTargetParentheticals(normalized,bundle,protectedTerms);
    }
    private static String duplicateOptions(String key,String target) {
        Set<String> equivalents=new LinkedHashSet<>();
        equivalents.add(target);
        KEYS.forEach((alias,term)->{if(term.key().equals(key))equivalents.add(alias);});
        return equivalents.stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(java.util.stream.Collectors.joining("|"));
    }
    private static String stripDuplicateTargetParentheticals(String text,ResourceBundle bundle,List<String> protectedTerms) {
        String updated=text;
        for(String key:bundle.keySet()) {
            String target=bundle.getString(key);
            if(target.isBlank())continue;
            String literal=Pattern.quote(target);
            Pattern pattern=Pattern.compile("("+literal+")\\h*(?:\\(\\h*"+literal+"\\h*\\)|（\\h*"+literal+"\\h*）)",
                    Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
            char[] protectedChars=ProtectedFacts.maskAuthorizedTerms(updated,protectedTerms).toCharArray();
            var identifier=IDENTIFIERS.matcher(updated);
            while(identifier.find())Arrays.fill(protectedChars,identifier.start(),identifier.end(),' ');
            String protectedView=new String(protectedChars);
            var matcher=pattern.matcher(updated);
            StringBuilder out=new StringBuilder();
            int pos=0;
            boolean changed=false;
            while(matcher.find()) {
                if(!protectedView.regionMatches(matcher.start(),updated,matcher.start(),matcher.end()-matcher.start()))continue;
                out.append(updated,pos,matcher.start()).append(matcher.group(1));
                pos=matcher.end();
                changed=true;
            }
            if(changed){out.append(updated,pos,updated.length());updated=out.toString();}
        }
        return updated;
    }
}
