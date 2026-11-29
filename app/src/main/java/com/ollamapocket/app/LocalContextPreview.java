package com.ollamapocket.app;

import java.util.List;

/** A read-only description of the same selection used by the local send path. */
final class LocalContextPreview {
    static final class Snapshot {
        final List<LocalChatTurns.Message> messages;
        final int includedPairs,excludedStoredMessages,characters;
        private Snapshot(List<LocalChatTurns.Message> source,List<LocalChatTurns.Message> selected){
            messages=selected;includedPairs=(selected.size()-1)/2;
            excludedStoredMessages=(source==null?0:source.size())-(selected.size()-1);
            int count=0;for(LocalChatTurns.Message m:selected)count+=m.content.length();characters=count;
        }
    }
    private LocalContextPreview(){}
    static Snapshot prepare(List<LocalChatTurns.Message> source,String rawDraft){
        if(!LocalChatTurns.validPrompt(rawDraft))throw new IllegalArgumentException("Context draft limit");
        String prompt=rawDraft.trim();
        return new Snapshot(source,LocalChatTurns.request(source,prompt));
    }
}
