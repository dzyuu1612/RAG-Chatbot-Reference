package com.blueai.rag.chat.service;

import java.util.*;
import java.util.regex.Pattern;

/** A bounded UI glossary, not a prose translator or factual verifier. */
final class UiTerminology {
    private UiTerminology() { }
    private record Term(String key,String sourceLanguage) { }
    private static final Map<String,Term> KEYS;
    private static final Pattern ALIASES;
    private static final Pattern IDENTIFIERS=Pattern.compile("https?://[^\\s<>\"'`，。；！？、（）【】《》“”]+|(?<![\\p{IsLatin}\\p{N}_])[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)+(?![\\p{IsLatin}\\p{N}_])|[a-zA-Z][a-zA-Z0-9.-]*:\\d+");
    static {
        Map<String,Term> keys=new LinkedHashMap<>();
        aliases(keys,"settings","Cài đặt","Settings");
        aliases(keys,"cellular","Di động","Cellular");
        aliases(keys,"cellularData","Dữ liệu di động","Cellular Data","Mobile Data");
        aliases(keys,"cellularOptions","Tùy chọn dữ liệu di động","Cellular Data Options","Mobile Data Options");
        aliases(keys,"roaming","Chuyển vùng dữ liệu","Data Roaming");
        aliases(keys,"lineOn","Bật đường dây này","Đường dây này","Turn on This Line");
        aliases(keys,"dataSwitching","Cho phép chuyển đổi dữ liệu di động","Allow Cellular Data Switching");
        aliases(keys,"travelEsim","eSIM du lịch","Travel eSIM");
        aliases(keys,"airplane","Chế độ máy bay","Airplane Mode");
        aliases(keys,"addEsim","Thêm eSIM","Add eSIM");
        aliases(keys,"scanQr","Quét mã QR","Scan QR Code");
        aliases(keys,"connections","Kết nối","Connections");
        aliases(keys,"simManager","Quản lý SIM","SIM Manager");
        aliases(keys,"mobileNetworks","Các mạng di động","Mobile Networks");
        KEYS=Map.copyOf(keys);
        String alternatives=keys.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(java.util.stream.Collectors.joining("|"));
        ALIASES=Pattern.compile("(?<![\\p{IsLatin}\\p{N}_])(?:"+alternatives+")(?![\\p{IsLatin}\\p{N}_])",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    }
    private static void aliases(Map<String,Term> keys,String key,String... values) {
        // Each entry lists Vietnamese aliases followed by its English platform label.
        for(int i=0;i<values.length;i++)keys.put(values[i].toLowerCase(Locale.ROOT),new Term(key,i==values.length-1?"en":"vi"));
    }
    static String normalize(String text,ReplyLanguagePolicy.State language,List<String> authorizedTerms) {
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
            case "ko-KR" -> outside.codePoints().anyMatch(cp->Character.UnicodeScript.of(cp)==Character.UnicodeScript.HANGUL);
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
            if(language.code().equals(term.sourceLanguage())){result.append(matcher.group());cursor=end;continue;}
            String key=term.key();String target=bundle.getString(key);
            // Remove only an identical, glossary-verified parenthetical repetition.
            String literal=Pattern.quote(target);
            var duplicate=Pattern.compile("^\\h*(?:\\(\\h*"+literal+"\\h*\\)|（\\h*"+literal+"\\h*）)").matcher(text.substring(end));
            if(duplicate.find()&&protectedText.regionMatches(end,text,end,duplicate.end()))end+=duplicate.end();
            boolean delimited=matcher.start()>0&&"(（「\"`“".indexOf(text.charAt(matcher.start()-1))>=0;
            result.append("ja-JP".equals(language.code())&&"lineOn".equals(key)&&!delimited?"「"+target+"」":target);cursor=end;
        }
        return result.append(text,cursor,text.length()).toString();
    }
}
