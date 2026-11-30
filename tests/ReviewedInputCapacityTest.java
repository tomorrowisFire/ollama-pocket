package com.ollamapocket.app;

public final class ReviewedInputCapacityTest {
    private static final String JSON = "application/json; charset=utf-8";
    private static final String LOW = "{\"error\":\"request (479 tokens) exceeds the available context size (128 tokens), try increasing it\"}";
    private static int count;
    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("capacity contract failed at case " + (count + 1));
        count++;
    }
    public static void main(String[] args) {
        require(ReviewedInputCapacity.rejected(400, JSON, LOW));
        require(ReviewedInputCapacity.rejected(400, " Application/Json ; charset=UTF-8",
                "\n{ \t\"error\" : \"" + LOW.substring(10,LOW.length()-2) + "\" }\n"));
        require(ReviewedInputCapacity.rejected(400, JSON, LOW.replace("479","128")));
        for (String invalid : new String[]{LOW.replace("479","127"),LOW.replace("128","0"),
                LOW.replace("128","0128"),LOW.replace("128","-128"),LOW.replace("479","1000000"),
                LOW.replace("try increasing it","try changing it"),LOW.replace("exceeds","approaches"),
                "{\"error\":\"top_logprobs must be between 0 and 20\"}",
                "{\"error\":\"the input length exceeds the context length\"}",
                LOW.substring(0, LOW.length()-1)+",\"error\":\"other\"}",
                LOW.substring(0, LOW.length()-1)+",\"unrelated\":1}",LOW+"{}", "0".repeat(4097), null}) {
            require(!ReviewedInputCapacity.rejected(400,JSON,invalid));
        }
        require(!ReviewedInputCapacity.rejected(413,JSON,LOW));
        require(!ReviewedInputCapacity.rejected(200,JSON,LOW));
        require(!ReviewedInputCapacity.rejected(400,"text/plain",LOW));
        require(!ReviewedInputCapacity.rejected(400,null,LOW));
        require(!new ReviewedInputCapacity.Rejected().getMessage().contains("479"));
        System.out.println("Reviewed local admission: " + count + " controls passed (JVM only).");
    }
}
