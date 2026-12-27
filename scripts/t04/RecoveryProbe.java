// Test-only crash protocol. No Android, transport, real prices or persistent user data.
import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import java.math.BigDecimal;

public final class RecoveryProbe {
    enum Stage { INTENT, DISPATCH, UNSENT, REPORTED, RETIRED }
    enum Purpose { PLAN }
    enum Unit { NONE, USD }
    record Event(UUID owner, UUID request, Stage stage) {}
    static final int LIMIT = 4, FRAME = 48;
    static final BigDecimal FIXTURE = new BigDecimal("0.00001234");
    static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("indeterminate");
    }
    static long checksum(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data, 0, FRAME-4);
        return crc.getValue();
    }
    static byte[] encode(Event e) {
        ByteBuffer b = ByteBuffer.allocate(FRAME);
        for (UUID id : List.of(e.owner,e.request))
            b.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
        boolean hasAmount = e.stage == Stage.REPORTED;
        b.put((byte)Purpose.PLAN.ordinal()).put((byte)e.stage.ordinal())
            .put((byte)(hasAmount ? Unit.USD : Unit.NONE).ordinal()).put((byte)(hasAmount ? FIXTURE.scale() : 0))
            .putLong(hasAmount ? FIXTURE.unscaledValue().longValueExact() : 0);
        b.putInt((int)checksum(b.array()));
        return b.array();
    }
    static void apply(Map<UUID,Event> states, Event e) throws IOException {
        Event prior = states.get(e.request);
        if (prior == null) require(states.size() < LIMIT && e.stage == Stage.INTENT);
        else {
            require(prior.owner.equals(e.owner));
            require(switch(prior.stage) {
                case INTENT -> e.stage == Stage.UNSENT || e.stage == Stage.DISPATCH;
                case DISPATCH -> e.stage == Stage.REPORTED || e.stage == Stage.RETIRED;
                default -> false;
            });
        }
        states.put(e.request,e);
    }
    static Map<UUID,Event> load(FileChannel f) throws IOException {
        long size = f.size();
        require(size <= LIMIT * 3 * FRAME && size % FRAME == 0);
        Map<UUID,Event> states = new HashMap<>();
        f.position(0);
        for (long pos = 0; pos < size; pos += FRAME) {
            ByteBuffer b = ByteBuffer.allocate(FRAME);
            while (b.hasRemaining()) require(f.read(b)>0);
            b.flip();
            UUID owner = new UUID(b.getLong(),b.getLong());
            UUID request = new UUID(b.getLong(),b.getLong());
            int stage = b.get(33);
            require(stage >= 0 && stage < Stage.values().length);
            Event e = new Event(owner,request,Stage.values()[stage]);
            require(Arrays.equals(b.array(),encode(e)));
            apply(states,e);
        }
        return states;
    }
    public static void main(String[] args) {
        try (var file = new RandomAccessFile(args[0],"rw");
             var f = file.getChannel(); var lock = f.lock()) {
            var states = load(f);
            if ("read".equals(args[1])) {
                long unsent = states.values().stream().filter(e->e.stage == Stage.UNSENT).count();
                long reported = states.values().stream().filter(e->e.stage == Stage.REPORTED).count();
                System.out.println((states.size()-unsent-reported)+" "+unsent+" "+reported);
                return;
            }
            Event e = new Event(UUID.fromString(args[2]),UUID.fromString(args[3]),Stage.valueOf(args[1]));
            apply(states,e);
            String fault = args[4];
            if ("write".equals(fault)) throw new IOException();
            var frame = ByteBuffer.wrap(encode(e));
            if ("partial".equals(fault)) frame.limit(13);
            while(frame.hasRemaining()) require(f.write(frame)>0);
            f.force(true);
            if ("partial".equals(fault) || "commit".equals(fault)) Runtime.getRuntime().halt(24);
            require(states.equals(load(f)));
            if ("kill".equals(fault)) {
                require(e.stage == Stage.DISPATCH);
                System.out.println("fake-dispatched");
                Runtime.getRuntime().halt(23);
            }
        } catch(IOException ex) {
            System.out.println("UNKNOWN");
            System.exit(2);
        }
    }
}
