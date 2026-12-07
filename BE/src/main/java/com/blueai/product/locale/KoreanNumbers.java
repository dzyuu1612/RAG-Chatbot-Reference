package com.blueai.product.locale;

import java.util.Map;
import java.util.regex.Pattern;

/** Exact bounded counts beside units, never a translation of arbitrary customer text. */
public final class KoreanNumbers {
    private KoreanNumbers() { }
    private static final Map<String,Integer> SMALL = Map.ofEntries(
            Map.entry("한",1),Map.entry("하나",1),Map.entry("첫",1),Map.entry("두",2),Map.entry("둘",2),
            Map.entry("세",3),Map.entry("셋",3),Map.entry("네",4),Map.entry("넷",4),Map.entry("다섯",5),
            Map.entry("여섯",6),Map.entry("일곱",7),Map.entry("여덟",8),Map.entry("아홉",9),Map.entry("열",10),
            Map.entry("스무",20),Map.entry("스물",20),Map.entry("서른",30),Map.entry("마흔",40),
            Map.entry("쉰",50),Map.entry("예순",60),Map.entry("일흔",70),Map.entry("여든",80),Map.entry("아흔",90));
    private static final Pattern QUANTITY = Pattern.compile(
            "(?<![\\p{IsHangul}])([영공일이삼사오육칠팔구십백천]+|(?:스물|서른|마흔|예순|일흔|여든|아흔|열|쉰)?(?:하나|둘|셋|넷|다섯|여섯|일곱|여덟|아홉|한|두|세|네)|스무|스물|서른|마흔|쉰|예순|일흔|여든|아흔|열)(?=\\s*(?:일(?!본)|날|주|개월|달|gb\\b|mb\\b))");

    public static String normalize(String text) {
        String value=text.replaceAll("(?<![\\p{IsHangul}])하루(?![\\p{IsHangul}])","1일")
                .replaceAll("(?<![\\p{IsHangul}])이틀(?![\\p{IsHangul}])","2일")
                .replaceAll("(?<![\\p{IsHangul}])사흘(?![\\p{IsHangul}])","3일")
                .replaceAll("(?<![\\p{IsHangul}])열흘(?![\\p{IsHangul}])","10일");
        var matcher=QUANTITY.matcher(value);StringBuilder result=new StringBuilder();
        while(matcher.find()) {
            Integer count=number(matcher.group());
            matcher.appendReplacement(result,count==null?java.util.regex.Matcher.quoteReplacement(matcher.group()):count.toString());
        }
        matcher.appendTail(result);return result.toString();
    }

    public static Integer number(String text) {
        if(SMALL.containsKey(text))return SMALL.get(text);
        for(var prefix:SMALL.entrySet()) if(prefix.getValue()>=10&&text.startsWith(prefix.getKey())) {
            Integer suffix=SMALL.get(text.substring(prefix.getKey().length()));
            if(suffix!=null&&suffix<10)return prefix.getValue()+suffix;
        }
        if(!text.matches("[영공일이삼사오육칠팔구십백천]+"))return null;
        int total=0,digit=0,lastUnit=10000;boolean pending=false;
        for(char ch:text.toCharArray()) {
            int unit=switch(ch){case '십'->10;case '백'->100;case '천'->1000;default->0;};
            if(unit>0) {
                if(unit>=lastUnit)return null;
                total+=(pending?digit:1)*unit;digit=0;pending=false;lastUnit=unit;
            } else {
                if(pending)return null;
                digit=switch(ch){case '일'->1;case '이'->2;case '삼'->3;case '사'->4;case '오'->5;case '육'->6;case '칠'->7;case '팔'->8;case '구'->9;default->0;};
                pending=true;
            }
        }
        int value=total+digit;return value<=3650?value:null;
    }
}
