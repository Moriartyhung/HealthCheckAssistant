package com.healthcheckassistant.v2.session.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.healthcheckassistant.v2.common.V2ApiException;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.util.HashMap;
import java.util.Set;

/** Local strict decoder: no changes to V1's shared ObjectMapper/coercion policy. */
@JsonDeserialize(using=CreateDraftSessionRequest.Decoder.class)
public record CreateDraftSessionRequest(String sessionCode,String versionCode,String startsAt,String endsAt,
        String timezoneRegion,String expectedRulesetRowVersion) {
    public record Validated(String sessionCode,String versionCode,OffsetDateTime startsAt,OffsetDateTime endsAt,
            String timezoneRegion,BigDecimal expectedRulesetRowVersion) {}
    public Validated validate() {
        text(sessionCode,64); text(versionCode,64); text(timezoneRegion,64);
        if (sessionCode.codePoints().anyMatch(Character::isWhitespace)
                || expectedRulesetRowVersion==null || !expectedRulesetRowVersion.matches("0|[1-9][0-9]{0,18}")) throw V2ApiException.invalid();
        try {
            if(!ZoneId.getAvailableZoneIds().contains(timezoneRegion)) throw V2ApiException.invalid();
            var zone=ZoneId.of(timezoneRegion);
            var start=time(startsAt,zone); var end=time(endsAt,zone);
            if(start!=null && end!=null && !end.isAfter(start)) throw invalidBusiness();
            return new Validated(sessionCode,versionCode,start,end,timezoneRegion,new BigDecimal(expectedRulesetRowVersion));
        } catch(DateTimeException e) { throw V2ApiException.invalid(); }
    }
    private static OffsetDateTime time(String raw,ZoneId zone) {
        if(raw==null) return null;
        if(raw.length()>40) throw V2ApiException.invalid();
        var value=OffsetDateTime.parse(raw);
        if(value.getYear()<1 || value.getYear()>9999 || value.getNano()%1000!=0
                || !zone.getRules().getOffset(value.toInstant()).equals(value.getOffset())) throw V2ApiException.invalid();
        return value;
    }
    private static void text(String value,int max) {
        if(value==null || value.isBlank() || value.codePointCount(0,value.length())>max
                || !value.equals(value.strip()) || value.codePoints().anyMatch(Character::isISOControl)) throw V2ApiException.invalid();
    }
    private static V2ApiException invalidBusiness() { return new V2ApiException(422,"SESSION_TIME_INVALID","場次時間範圍不正確"); }
    public static final class Decoder extends JsonDeserializer<CreateDraftSessionRequest> {
        private static final Set<String> FIELDS=Set.of("sessionCode","versionCode","startsAt","endsAt","timezoneRegion","expectedRulesetRowVersion");
        @Override public CreateDraftSessionRequest deserialize(JsonParser parser,DeserializationContext context) throws IOException {
            if(!parser.isExpectedStartObjectToken()) throw bad(parser);
            var values=new HashMap<String,String>();
            while(parser.nextToken()!=JsonToken.END_OBJECT) {
                if(parser.currentToken()!=JsonToken.FIELD_NAME) throw bad(parser);
                String name=parser.currentName();
                if(!FIELDS.contains(name) || values.containsKey(name)) throw bad(parser);
                JsonToken token=parser.nextToken();
                if(token!=JsonToken.VALUE_STRING && token!=JsonToken.VALUE_NULL) throw bad(parser);
                values.put(name,token==JsonToken.VALUE_NULL?null:parser.getText());
            }
            // This DTO is a top-level command, never a nested shared model. Reject a second JSON value.
            if(parser.nextToken()!=null) throw bad(parser);
            return new CreateDraftSessionRequest(values.get("sessionCode"),values.get("versionCode"),values.get("startsAt"),
                    values.get("endsAt"),values.get("timezoneRegion"),values.get("expectedRulesetRowVersion"));
        }
        private JsonMappingException bad(JsonParser parser) { return JsonMappingException.from(parser,"Invalid draft session request"); }
    }
}
