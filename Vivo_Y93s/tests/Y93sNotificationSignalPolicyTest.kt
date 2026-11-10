package com.familyautoanswer.app
fun main() {
    val cls = Y93sNotificationSignalPolicy
    fun eval(f: Boolean=false,c: Boolean=false,e: Boolean=false,o: Boolean=false,age: Long=1_000L,snap: Boolean=false) =
        cls.classify(f,c,e,o,age,snap).confirmed
    check(eval(f=true))
    check(eval(c=true))
    check(eval(e=true))
    check(eval(f=true,c=true,o=true))
    check(!eval(e=true,snap=true))
    check(!eval()) // ordinary message with only a contentIntent cannot promote
    check(!eval(c=true,o=true))
    check(!eval(f=true,snap=true))
    check(!eval(f=true,age=30_001L))
    check(!eval(f=true,age=-1L))
    check(!eval(c=true,age=60_000L))
    check(cls.classify(false,false,false,false,0L,false).reason == "opaque_message_or_unknown")
    println("PASS: Y93s OS notification signal policy (12 checks)")
}
