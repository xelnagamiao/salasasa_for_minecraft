package cn.satori.mahjong.client;

import com.google.gson.JsonParser;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.*;
import io.netty.handler.codec.http.websocketx.*;

import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentLinkedQueue;
import com.google.gson.JsonObject;

/** Isolated test endpoint used only by the production-client capture scenario. */
final class CaptureRoomService implements AutoCloseable {
    private final EventLoopGroup io = new NioEventLoopGroup(1);
    private final Channel listener;
    final ConcurrentLinkedQueue<JsonObject> actions = new ConcurrentLinkedQueue<>();
    private final java.util.function.Function<JsonObject,JsonObject> fixture;
    CaptureRoomService() {this(request -> null);}
    CaptureRoomService(java.util.function.Function<JsonObject,JsonObject> fixture) {
        this.fixture=fixture;
        listener = new ServerBootstrap().group(io).channel(NioServerSocketChannel.class)
            .childHandler(new ChannelInitializer<SocketChannel>() {
                @Override protected void initChannel(SocketChannel socket) {
                    var config = WebSocketServerProtocolConfig.newBuilder().websocketPath("/game").checkStartsWith(true).build();
                    socket.pipeline().addLast(new HttpServerCodec(),new HttpObjectAggregator(65536),new WebSocketServerProtocolHandler(config),new Messages());
                }
            }).bind("127.0.0.1",0).syncUninterruptibly().channel();
    }
    String uri(){return "ws://127.0.0.1:"+((InetSocketAddress)listener.localAddress()).getPort()+"/game";}
    @Override public void close(){listener.close().syncUninterruptibly();io.shutdownGracefully();}
    private final class Messages extends SimpleChannelInboundHandler<TextWebSocketFrame> {
        @Override protected void channelRead0(ChannelHandlerContext ctx,TextWebSocketFrame frame){
            var request=JsonParser.parseString(frame.text()).getAsJsonObject();
            if (request.has("TileId") || request.has("action")) actions.add(request);
            if (!request.get("type").getAsString().equals("ping"))
                System.out.println("CAPTURE_TEST_REQUEST " + request.get("type").getAsString());
            var scripted=fixture.apply(request);
            if(scripted!=null){ctx.writeAndFlush(new TextWebSocketFrame(scripted.toString()));return;}
            String response = switch(request.get("type").getAsString()){
                case "register" -> """
                    {"type":"login","success":true,"login_info":{"user_id":1234}}
                    """;
                case "room/get_room_list" -> """
                    {"type":"room/get_room_list","success":true,"room_list":[
                    {"room_id":"101","room_name":"国标测试桌","room_rule":"guobiao","max_player":4},
                    {"room_id":"102","room_name":"立直测试桌","room_rule":"riichi","max_player":4},
                    {"room_id":"103","room_name":"川麻换三张桌","room_rule":"sichuan","sub_rule":"sichuan/xuezhan_exchange","max_player":4},
                    {"room_id":"104","room_name":"血流测试桌","room_rule":"sichuan","sub_rule":"sichuan/xueliu","max_player":4}]}
                    """;
                case "room/join_room" -> """
                    {"type":"room/join_room","success":true,"room_info":{"room_id":"101","room_name":"国标测试桌","room_rule":"guobiao","host_user_id":1234,"roster_revision":1,"player_list":[1234],"seat_list":[1234,-1,-1,-1],"player_settings":{"1234":{"username":"table_guest"}}}}
                    """;
                default -> null;
            };
            if(response!=null)ctx.writeAndFlush(new TextWebSocketFrame(response));
        }
    }
}
