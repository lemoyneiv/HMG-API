package t;

// A bridge method: call() returning Object (made by javac) beside call() returning Integer, the
// same name and parameters. Integer sorts first in the dex, so a key without the return type
// kept only the bridge, which names no field, and lost the real call()'s access of yes.
public class Bridge implements java.util.concurrent.Callable<Integer> {
    Integer yes;

    public Integer call() {
        return yes;
    }
}
