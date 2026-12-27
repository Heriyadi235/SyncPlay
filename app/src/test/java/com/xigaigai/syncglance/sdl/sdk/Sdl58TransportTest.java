package com.xigaigai.syncglance.sdl.sdk;

import com.smartdevicelink.proxy.rpc.AddSubMenuResponse;
import com.smartdevicelink.proxy.rpc.ReadDID;
import com.smartdevicelink.proxy.rpc.ReadDIDResponse;
import com.smartdevicelink.proxy.rpc.Show;
import com.smartdevicelink.proxy.rpc.ShowResponse;
import com.smartdevicelink.proxy.rpc.listeners.OnRPCResponseListener;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class Sdl58TransportTest {
    @Test public void menuReplyCannotCompleteReadDidWithSameNumber() {
        List<String> mismatches = new ArrayList<>();
        List<Object> replies = new ArrayList<>();
        ReadDID request = new ReadDID();
        request.setCorrelationID(5);
        OnRPCResponseListener callback = new Sdl58Transport(r -> {}, mismatches::add)
                .listener(request, replies::add);
        callback.onResponse(5, new AddSubMenuResponse());
        assertTrue(replies.isEmpty());
        assertEquals(Collections.singletonList("ReadDID"), mismatches);
        ReadDIDResponse expected = new ReadDIDResponse();
        callback.onResponse(5, expected);
        assertEquals(Collections.singletonList(expected), replies);
    }

    @Test public void wrongNumberAndDuplicateReplies() {
        List<String> events = new ArrayList<>();
        Show show = new Show();
        show.setCorrelationID(17);
        Sdl58Transport transport = new Sdl58Transport(r -> {}, events::add);
        OnRPCResponseListener callback = transport.listener(show, reply -> events.add("确认"));
        callback.onResponse(16, new ShowResponse());
        callback.onResponse(17, new ShowResponse());
        callback.onResponse(17, new ShowResponse());
        assertEquals(Arrays.asList("Show", "确认"), events);
    }

    @Test(expected = IllegalStateException.class) public void sendFailurePropagates() throws Exception {
        new Sdl58Transport(r -> { throw new IllegalStateException(); }, name -> fail())
                .send(new Show(), response -> fail());
    }
}
