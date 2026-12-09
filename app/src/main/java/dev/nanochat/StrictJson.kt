package dev.nanochat

internal sealed interface JsonValue {
    data class Obj(val fields: Map<String,JsonValue>):JsonValue
    data class Arr(val items: List<JsonValue>):JsonValue
    data class Str(val value:String):JsonValue
    data class Scalar(val raw:String):JsonValue
}

internal object StrictJson {
    fun parse(source:String):JsonValue = Parser(source).read()
    fun printed(value:JsonValue):String = buildString { write(value,0) }

    private fun StringBuilder.write(value:JsonValue,depth:Int) {
        fun newline(n:Int) { append('\n'); repeat(n){append("  ")} }
        when(value) {
            is JsonValue.Obj -> {
                append('{')
                value.fields.entries.forEachIndexed { index,(key,item) ->
                    if(index>0)append(',')
                    newline(depth+1); quoted(key); append(": "); write(item,depth+1)
                }
                if(value.fields.isNotEmpty()) newline(depth)
                append('}')
            }
            is JsonValue.Arr -> {
                append('[')
                value.items.forEachIndexed { index,item ->
                    if(index>0)append(',')
                    newline(depth+1); write(item,depth+1)
                }
                if(value.items.isNotEmpty()) newline(depth)
                append(']')
            }
            is JsonValue.Str -> quoted(value.value)
            is JsonValue.Scalar -> append(value.raw)
        }
    }

    private fun StringBuilder.quoted(s:String) {
        append('"')
        for(c in s) when(c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\r' -> append("\\r")
            '\n' -> append("\\n")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000c' -> append("\\f")
            in '\u0000'..'\u001f', in '\ud800'..'\udfff' -> append("\\u"+c.code.toString(16).padStart(4,'0'))
            else -> append(c)
        }
        append('"')
    }

    private class Parser(private val s:String) {
        private var i=0
        private val numeric=Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
        fun read():JsonValue { val result=value(0); space();require(i==s.length){ "Dodatkowe dane po JSON, pozycja ${i+1}." };return result }
        private fun space(){ while(s.getOrNull(i) in listOf(' ','\t','\r','\n')) i++ }
        private fun accept(c:Char):Boolean {space();if(s.getOrNull(i)!=c) return false;i++;return true}
        private fun fail(reason:String):Nothing=error("$reason (pozycja ${i+1}).")
        private fun value(depth:Int):JsonValue {
            require(depth<=50){"JSON przekracza 50 poziomów zagnieżdżenia."}
            space()
            return when(val c=s.getOrNull(i)){
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> JsonValue.Str(string())
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                '-',in '0'..'9' -> {
                    val m=numeric.matchAt(s,i) ?: fail("Nieprawidłowa liczba")
                    i=m.range.last+1;JsonValue.Scalar(m.value)
                }
                else -> fail(if(c==null)"Brak wartości" else "Nieoczekiwany znak")
            }
        }
        private fun literal(text:String):JsonValue {
            if(!s.startsWith(text,i))fail("Nieprawidłowa wartość")
            i+=text.length;return JsonValue.Scalar(text)
        }
        private fun obj(depth:Int):JsonValue {
            i++; val fields=linkedMapOf<String,JsonValue>()
            if(accept('}')) return JsonValue.Obj(fields)
            while(true){
                space();val key=string()
                require(key !in fields){ "Powtórzony klucz: ${key.take(80)}." }
                if(!accept(':'))fail("Brak dwukropka")
                fields[key]=value(depth+1)
                if(accept('}'))return JsonValue.Obj(fields)
                if(!accept(','))fail("Brak przecinka albo końca obiektu")
            }
        }
        private fun array(depth:Int):JsonValue {
            i++; val items=mutableListOf<JsonValue>()
            if(accept(']'))return JsonValue.Arr(items)
            while(true){
                items.add(value(depth+1))
                if(accept(']'))return JsonValue.Arr(items)
                if(!accept(','))fail("Brak przecinka albo końca tablicy")
            }
        }
        private fun string():String {
            if(s.getOrNull(i)!='"')fail("Wymagany tekst w cudzysłowie")
            i++;val b=StringBuilder()
            while(i<s.length) {
                val c=s[i++]
                if(c=='"')return b.toString()
                if(c<' ')fail("Niedozwolony znak sterujący w tekście")
                if(c!='\\'){ b.append(c);continue }
                val escaped=s.getOrNull(i++)?:fail("Niedokończona sekwencja znaku")
                b.append(when(escaped){
                    '"','\\','/'->escaped
                    'b'->'\b'; 'f'->'\u000c'; 'n'->'\n'; 'r'->'\r'; 't'->'\t'
                    'u'->{
                        if(i+4>s.length)fail("Niepełny zapis Unicode")
                        val hex=s.substring(i,i+4)
                        if(!hex.all{it in '0'..'9'||it in 'a'..'f'||it in 'A'..'F'})fail("Nieprawidłowy Unicode")
                        i+=4;hex.toInt(16).toChar()
                    }
                    else->fail("Nieznany zapis znaku")
                })
            }
            fail("Niedomknięty tekst")
        }
    }
}
