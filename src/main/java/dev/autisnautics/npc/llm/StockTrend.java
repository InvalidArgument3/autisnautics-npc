package dev.autisnautics.npc.llm;

import java.util.ArrayDeque;
import java.util.Locale;

/** Net inventory movement across up to one game minute of contiguous readings. */
final class StockTrend {
    private record Sample(long tick,long value){}
    private final ArrayDeque<Sample> window=new ArrayDeque<>();
    void reset(){window.clear();}
    void sample(long tick,long value){
        if(!window.isEmpty() && (tick<=window.getLast().tick || tick-window.getLast().tick>200))reset();
        while(!window.isEmpty() && tick-window.getFirst().tick>1200)window.removeFirst();
        window.addLast(new Sample(tick,value));
    }
    String rate(){
        if(window.size()<2)return "";
        var start=window.getFirst();
        var end=window.getLast();
        long ticks=end.tick-start.tick;
        return String.format(Locale.ROOT," | net %+.1f/min over %.1fs",(end.value-start.value)*1200.0/ticks,ticks/20.0);
    }
}
