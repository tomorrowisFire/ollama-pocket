package com.ollamapocket.app;

import java.util.ArrayList;
import java.util.List;

public final class LocalContextPreviewTest {
    private static int checks;
    private static void ok(boolean value){checks++;if(!value)throw new AssertionError("check "+checks);}
    private static LocalChatTurns.Message m(String role,String text){return new LocalChatTurns.Message(role,text);}
    private static void rejects(String draft){
        checks++;try{LocalContextPreview.prepare(null,draft);}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid draft accepted");
    }
    public static void main(String[] args){
        LocalContextPreview.Snapshot empty=LocalContextPreview.prepare(null,"  Question 질문 😀  ");
        ok(empty.includedPairs==0&&empty.excludedStoredMessages==0&&empty.messages.size()==1);
        ok(empty.messages.get(0).content.equals("Question 질문 😀"));
        ok(empty.characters=="Question 질문 😀".length());
        List<LocalChatTurns.Message> history=new ArrayList<>();
        for(int i=0;i<18;i++){history.add(m("user","q"+i));history.add(m("assistant","a"+i));}
        List<LocalChatTurns.Message> before=new ArrayList<>(history);
        LocalContextPreview.Snapshot selected=LocalContextPreview.prepare(history,"next");
        ok(selected.includedPairs==15&&selected.excludedStoredMessages==6&&selected.messages.size()==31);
        ok(selected.messages.get(0)==history.get(6)&&selected.messages.get(29)==history.get(35));
        ok(history.equals(before)&&history.size()==36);
        List<LocalChatTurns.Message> actual=LocalChatTurns.request(history,"next");
        for(int i=0;i<actual.size();i++)ok(actual.get(i).role.equals(selected.messages.get(i).role)&&actual.get(i).content.equals(selected.messages.get(i).content));
        try{selected.messages.clear();throw new AssertionError("mutable selection");}catch(UnsupportedOperationException expected){checks++;}
        history.clear();ok(selected.messages.size()==31);
        history.add(m("assistant","orphan"));history.add(null);history.add(m("system","data"));
        history.add(m("user","한글\r\n日本語 😀"));history.add(m("assistant","answer\r\nline"));history.add(m("user","unfinished"));
        LocalContextPreview.Snapshot mixed=LocalContextPreview.prepare(history,"last");
        ok(mixed.includedPairs==1&&mixed.excludedStoredMessages==4&&mixed.messages.size()==3);
        ok(mixed.messages.get(0).content.equals("한글\r\n日本語 😀")&&mixed.messages.get(1).content.equals("answer\r\nline"));
        int total=0;for(LocalChatTurns.Message message:mixed.messages)total+=message.content.length();ok(mixed.characters==total);
        history.clear();history.add(m("user","u".repeat(16000)));history.add(m("assistant","a".repeat(16000)));
        LocalContextPreview.Snapshot boundary=LocalContextPreview.prepare(history,"p".repeat(16000));
        ok(boundary.characters==48000&&boundary.includedPairs==1&&boundary.excludedStoredMessages==0);
        history.set(1,m("assistant","a".repeat(16001)));
        LocalContextPreview.Snapshot over=LocalContextPreview.prepare(history,"p".repeat(16000));
        ok(over.characters==16000&&over.includedPairs==0&&over.excludedStoredMessages==2);
        history.set(1,m("assistant","invalid\u0000"));
        ok(LocalContextPreview.prepare(history,"valid").excludedStoredMessages==2);
        for(String invalid:new String[]{null,""," \r\n\t ","\u200b","\ud800","\udc00","ba\u0000d","bad\u0000","x".repeat(16001)," "+"x".repeat(16000)})rejects(invalid);
        System.out.println("PASS: LocalContextPreviewTest "+checks+" exact selection and read-only preview checks");
    }
}
