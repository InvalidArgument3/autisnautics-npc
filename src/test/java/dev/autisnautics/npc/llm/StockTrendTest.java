package dev.autisnautics.npc.llm;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StockTrendTest {
    @Test void measuresNetChangeOverTheLastMinute(){
        var trend=new StockTrend();
        trend.sample(0,100);
        for(int i=1;i<=13;i++)trend.sample(i*100,2*i);
        assertEquals(" | net +24.0/min over 60.0s",trend.rate());
        trend.sample(1400,0);
        assertEquals(" | net -4.0/min over 60.0s",trend.rate());
    }
    @Test void forgetsRatesAcrossGapsOrClockChanges(){
        var trend=new StockTrend();
        trend.sample(100,10);
        trend.sample(400,20);
        assertEquals("",trend.rate());
        trend.sample(500,19);
        assertFalse(trend.rate().isEmpty());
        trend.sample(10,16);
        assertEquals("",trend.rate());
        trend.sample(110,20);
        trend.reset();
        assertEquals("",trend.rate());
    }
}
