package gtnhclienttweaks.maintenance;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Dependency-free JSON codec for the lightweight maintenance tools. */
public final class Json {
    private Json() {}
    public static Object read(Path path) throws IOException {
        return parse(Files.readString(path));
    }
    public static void write(Path path, Object value) throws IOException {
        Files.writeString(path, stringify(value)+"\n");
    }
    public static Object parse(String value) {
        Parser p = new Parser(value);
        Object result=p.value();
        p.space();
        if(p.i!=value.length()) throw p.error();
        return result;
    }
    @SuppressWarnings("unchecked")
    public static Map<String,Object> object(Object value) {
        if (!(value instanceof Map)) throw new IllegalArgumentException("Expected JSON object");
        return (Map<String,Object>)value;
    }
    @SuppressWarnings("unchecked")
    public static List<Object> array(Object value) {
        if (!(value instanceof List)) throw new IllegalArgumentException("Expected JSON array");
        return (List<Object>)value;
    }
    public static String stringify(Object value) {
        StringBuilder out=new StringBuilder();
        append(out,value);
        return out.toString();
    }
    private static void append(StringBuilder out,Object value) {
        if(value==null) out.append("null");
        else if(value instanceof String s) {
            out.append('"');
            for(int i=0;i<s.length();i++) {
                char ch=s.charAt(i);
                switch(ch) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    case '\b' -> out.append("\\b");
                    case '\f' -> out.append("\\f");
                    default -> {
                        if(ch<32 || (Character.isSurrogate(ch)
                            && !(Character.isHighSurrogate(ch) && i+1<s.length()
                                && Character.isLowSurrogate(s.charAt(i+1)))
                            && !(Character.isLowSurrogate(ch) && i>0
                                && Character.isHighSurrogate(s.charAt(i-1)))))
                            out.append(String.format("\\u%04x",(int)ch));
                        else out.append(ch);
                    }
                }
            }
            out.append('"');
        } else if(value instanceof Boolean || value instanceof Byte || value instanceof Short
            || value instanceof Integer || value instanceof Long || value instanceof java.math.BigInteger
            || value instanceof BigDecimal) out.append(value);
        else if(value instanceof Map<?,?> m) {
            out.append('{');
            boolean first=true;
            for(var entry:m.entrySet()) {
                if(!(entry.getKey() instanceof String)) throw new IllegalArgumentException("JSON key must be a string");
                if(!first)out.append(',');
                first=false;
                append(out,entry.getKey());
                out.append(':');
                append(out,entry.getValue());
            }
            out.append('}');
        } else if(value instanceof Iterable<?> list) {
            out.append('[');
            boolean first=true;
            for(Object item:list){
                if(!first)out.append(',');
                first=false;
                append(out,item);
            }
            out.append(']');
        }
        else throw new IllegalArgumentException("Unsupported JSON value: "+value.getClass().getSimpleName());
    }
    private static final class Parser {
        final String s;
        int i, depth;
        Parser(String s){this.s=Objects.requireNonNull(s);}
        IllegalArgumentException error(){return new IllegalArgumentException("Invalid JSON at offset "+i);}
        void space(){while(i<s.length() && " \n\r\t".indexOf(s.charAt(i))>=0)i++;}
        boolean take(char c){
            space();
            if(i<s.length()&&s.charAt(i)==c){
                i++;
                return true;
            }
            return false;
        }
        void need(char c){if(!take(c))throw error();}
        Object value(){
            space();
            if(i>=s.length()||++depth>256)throw error();
            try {
                return switch(s.charAt(i)) {
                    case '"' -> string();
                    case '{' -> object();
                    case '[' -> array();
                    case 't' -> literal("true",true);
                    case 'f' -> literal("false",false);
                    case 'n' -> literal("null",null);
                    default -> number();
                };
            } finally {depth--;}
        }
        Object literal(String text,Object result){
            if(!s.startsWith(text,i))throw error();
            i+=text.length();
            return result;
        }
        String string(){
            need('"');
            StringBuilder out=new StringBuilder();
            while(i<s.length()){
                char ch=s.charAt(i++);
                if(ch=='"')return out.toString();
                if(ch<32)throw error();
                if(ch!='\\'){
                    out.append(ch);
                    continue;
                }
                if(i>=s.length())throw error();
                char esc=s.charAt(i++);
                switch(esc){
                    case '"','\\','/'->out.append(esc);
                    case 'n'->out.append('\n');
                    case 'r'->out.append('\r');
                    case 't'->out.append('\t');
                    case 'b'->out.append('\b');
                    case 'f'->out.append('\f');
                    case 'u'->{
                        if(i+4>s.length())throw error();
                        int n=0;
                        for(int j=0;j<4;j++){
                            char h=s.charAt(i++);
                            int digit=h<128?Character.digit(h,16):-1;
                            if(digit<0)throw error();
                            n=n*16+digit;
                        }
                        out.append((char)n);
                    }
                    default->throw error();
                }
            }
            throw error();
        }
        Map<String,Object> object(){
            need('{');
            Map<String,Object> result=new LinkedHashMap<>();
            if(take('}'))return result;
            do{
                String key=string();
                need(':');
                if(result.containsKey(key))throw error();
                result.put(key,value());
            }while(take(','));
            need('}');
            return result;
        }
        List<Object> array(){
            need('[');
            List<Object> result=new ArrayList<>();
            if(take(']'))return result;
            do{result.add(value());}while(take(','));
            need(']');
            return result;
        }
        Object number(){
            int start=i;
            if(i<s.length()&&s.charAt(i)=='-')i++;
            if(i>=s.length())throw error();
            if(s.charAt(i)=='0')i++;
            else{
                if(s.charAt(i)<'1'||s.charAt(i)>'9')throw error();
                digits();
            }
            boolean decimal=false;
            if(i<s.length()&&s.charAt(i)=='.'){
                decimal=true;
                i++;
                digits();
            }
            if(i<s.length()&&"eE".indexOf(s.charAt(i))>=0){
                decimal=true;
                i++;
                if(i<s.length()&&"+-".indexOf(s.charAt(i))>=0)i++;
                digits();
            }
            String raw=s.substring(start,i);
            try{return decimal?new BigDecimal(raw):Long.valueOf(raw);}
            catch(NumberFormatException e){
                try{return new BigDecimal(raw);}
                catch(NumberFormatException bad){throw error();}
            }
        }
        void digits(){
            int start=i;
            while(i<s.length()&&s.charAt(i)>='0'&&s.charAt(i)<='9')i++;
            if(i==start)throw error();
        }
    }
}
