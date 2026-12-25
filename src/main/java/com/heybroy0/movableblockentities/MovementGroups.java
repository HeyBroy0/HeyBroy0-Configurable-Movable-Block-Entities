package com.heybroy0.movableblockentities;

import com.heybroy0.movableblockentities.api.PistonMovingBlockEntityInvoker;
import com.heybroy0.movableblockentities.api.PistonMovementMemberHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickContainerAccess;
import net.minecraft.world.ticks.TickPriority;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Tracks every block resolved by one piston operation as a persistent push
 * group. A group is attached to every moving-piston block entity and is only
 * finalized after every member is present and ready to land.
 */
public final class MovementGroups {
    private static final String SAVE_KEY = "movableblockentities_movement";
    private static final Object STATE_LOCK = new Object();

    private static final ThreadLocal<Deque<Operation>> OPERATIONS =
            ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Set<Group>> FINALIZING =
            ThreadLocal.withInitial(HashSet::new);

    /** Active group members indexed by their destination block position. */
    private static final Map<Level, Map<BlockPos, PushMember>> MOVING = new WeakHashMap<>();
    /** Active groups, including members whose moved states have already landed. */
    private static final Map<Level, Map<UUID, Group>> GROUPS = new WeakHashMap<>();

    private MovementGroups() {
    }

    public static void begin(Level level) {
        OPERATIONS.get().push(new Operation(level, new Group(UUID.randomUUID())));
    }

    public static void end(Level level) {
        Deque<Operation> stack = OPERATIONS.get();
        if (!stack.isEmpty()) {
            Operation operation = stack.pop();
            if (operation.level == level) {
                Group group = operation.group;
                for (PushMember member : new ArrayList<>(group.members.values())) {
                    if (!member.attached) {
                        discardUnattached(member);
                    }
                }

                synchronized (STATE_LOCK) {
                    group.expectedMemberCount = group.members.size();
                    if (group.members.isEmpty()) {
                        removeGroup(level, group);
                    } else {
                        GROUPS.computeIfAbsent(level, ignored -> new HashMap<>())
                                .put(group.id, group);
                    }
                }
            } else {
                stack.clear();
            }
        }
        if (stack.isEmpty()) {
            OPERATIONS.remove();
        }
    }

    /**
     * Called while the resolver still exposes the original source states.
     * All members of the resolved list receive stable IDs in one UUID group.
     */
    public static void captureResolved(Level level, List<BlockPos> sources, Direction movementDirection) {
        Deque<Operation> stack = OPERATIONS.get();
        if (stack.isEmpty() || level == null || level.isClientSide()) {
            return;
        }

        Operation operation = stack.peek();
        if (operation.level != level) {
            return;
        }

        Group group = operation.group;
        group.clear();
        int sequence = 0;

        for (BlockPos sourcePosition : sources) {
            BlockPos source = sourcePosition.immutable();
            if (group.membersBySource.containsKey(source)) {
                continue;
            }

            BlockState movedState = level.getBlockState(source);
            if (movedState.isAir()) {
                continue;
            }

            BlockPos destination = source.relative(movementDirection).immutable();
            PushMember member = new PushMember(
                    group,
                    new MemberIdentity(group.id, sequence++),
                    source,
                    destination,
                    movedState
            );

            String tickMode = PistonBehavior.settings(movedState).scheduledTicks();
            if ("TRANSFER".equals(tickMode) || "DUPLICATE".equals(tickMode)) {
                LevelChunkTicks<Block> sourceTicks = blockTicks(level, source);
                if (sourceTicks != null) {
                    List<ScheduledTick<Block>> scheduledTicks = sourceTicks.getAll()
                            .filter(tick -> tick.pos().equals(source)
                                    && tick.type() == movedState.getBlock())
                            .toList();
                    if (!scheduledTicks.isEmpty()) {
                        member.snapshot = new MoveSnapshot(
                                source, movedState.getBlock(), scheduledTicks, tickMode
                        );
                    }
                }
            }

            group.members.put(member.identity.sequence(), member);
            group.membersBySource.put(source, member);
            group.membersByDestination.put(destination, member);
        }

        group.expectedMemberCount = group.members.size();
        if (!group.members.isEmpty()) {
            synchronized (STATE_LOCK) {
                GROUPS.computeIfAbsent(level, ignored -> new HashMap<>()).put(group.id, group);
            }
        }
    }

    /**
     * Attaches a resolver member to its moving-piston entity. Transfer-mode
     * ticks are removed from the source as soon as the source has become a
     * moving piston; the snapshot travels with the entity until landing.
     */
    public static void register(Level level, PistonMovingBlockEntity entity) {
        if (level == null || level.isClientSide() || entity == null) {
            return;
        }

        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        if (holder.movableblockentities$getMovementMember() != null) {
            return;
        }

        PersistentMovementData persisted = holder.movableblockentities$getPersistedMovementData();
        if (persisted != null) {
            registerPersisted(level, entity, persisted);
            return;
        }

        Deque<Operation> stack = OPERATIONS.get();
        if (stack.isEmpty() || stack.peek().level != level) {
            return;
        }

        BlockPos destination = entity.getBlockPos().immutable();
        PushMember member = stack.peek().group.membersByDestination.get(destination);
        if (member == null || !member.expectedState.equals(entity.getMovedState())) {
            return;
        }

        synchronized (STATE_LOCK) {
            Map<BlockPos, PushMember> world = MOVING.computeIfAbsent(level, ignored -> new HashMap<>());
            PushMember existing = world.get(destination);
            if (existing != null && existing != member && !existing.landed) {
                return;
            }

            holder.movableblockentities$setMovementMember(member);
            member.movingEntity = entity;
            member.attached = true;
            world.put(destination, member);
        }

        if (member.snapshot != null && "TRANSFER".equals(member.snapshot.tickMode)) {
            removeSourceTicks(level, member.snapshot);
        }
    }

    private static void registerPersisted(
            Level level,
            PistonMovingBlockEntity entity,
            PersistentMovementData data
    ) {
        if (data.memberCount() <= 0 || data.memberSequence() < 0
                || data.memberSequence() >= data.memberCount()) {
            return;
        }

        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        BlockPos destination = entity.getBlockPos().immutable();
        PushMember member;

        synchronized (STATE_LOCK) {
            Group group = GROUPS.computeIfAbsent(level, ignored -> new HashMap<>())
                    .computeIfAbsent(data.groupId(), Group::new);
            group.expectedMemberCount = Math.max(group.expectedMemberCount, data.memberCount());

            PushMember existing = group.members.get(data.memberSequence());
            if (existing != null && existing.movingEntity == entity) {
                holder.movableblockentities$setPersistedMovementData(null);
                return;
            }
            if (existing != null) {
                Map<BlockPos, PushMember> world = MOVING.get(level);
                if (world != null) {
                    world.remove(existing.destination, existing);
                }
                group.remove(existing);
            }

            member = new PushMember(
                    group,
                    new MemberIdentity(data.groupId(), data.memberSequence()),
                    data.source(),
                    destination,
                    entity.getMovedState()
            );
            member.snapshot = snapshotFromData(data, entity.getMovedState().getBlock());
            member.movingEntity = entity;
            member.attached = true;

            group.members.put(member.identity.sequence(), member);
            group.membersBySource.put(member.source, member);
            group.membersByDestination.put(destination, member);

            Map<BlockPos, PushMember> world = MOVING.computeIfAbsent(level, ignored -> new HashMap<>());
            PushMember occupant = world.get(destination);
            if (occupant != null && occupant != member && !occupant.landed) {
                group.remove(member);
                return;
            }
            world.put(destination, member);
            holder.movableblockentities$setMovementMember(member);
            holder.movableblockentities$setPersistedMovementData(null);
        }

        if (member.snapshot != null && "TRANSFER".equals(member.snapshot.tickMode)) {
            removeSourceTicks(level, member.snapshot);
        }
    }

    /**
     * The entire push group remains eligible for the survival exemption until
     * all its members have landed. This includes members already placed while
     * other members are still completing their movement.
     */
    public static boolean shouldPreserveMovingMember(Level level, BlockPos position, BlockState state) {
        synchronized (STATE_LOCK) {
            Map<BlockPos, PushMember> world = MOVING.get(level);
            PushMember member = world == null ? null : world.get(position);
            return member != null
                    && !member.group.completed
                    && member.expectedState.equals(state)
                    && member.group.members.get(member.identity.sequence()) == member;
        }
    }

    /**
     * Called at finalTick HEAD. If any part of the saved group is not loaded,
     * defer landing. Otherwise finish every member as one operation before
     * allowing the initiating member to run its own finalTick.
     *
     * @return true when the current finalTick must be deferred.
     */
    public static boolean beforeFinalTick(PistonMovingBlockEntity entity) {
        if (entity == null || entity.getLevel() == null || entity.getLevel().isClientSide()) {
            return false;
        }

        PushMember own = ((PistonMovementMemberHolder) entity)
                .movableblockentities$getMovementMember();
        if (own == null) {
            return false;
        }

        Group group = own.group;
        Set<Group> guard = FINALIZING.get();
        if (guard.contains(group)) {
            return false;
        }

        List<PushMember> members;
        synchronized (STATE_LOCK) {
            if (group.completed) {
                return false;
            }
            if (!group.isFullyAttached()) {
                return true;
            }
            members = new ArrayList<>(group.members.values());
        }

        guard.add(group);
        try {
            for (PushMember member : members) {
                if (member == own || member.landed || member.movingEntity == null) {
                    continue;
                }
                ((PistonMovingBlockEntityInvoker) (Object) member.movingEntity)
                        .movableblockentities$invokeFinalTick();
            }
        } finally {
            guard.remove(group);
            if (guard.isEmpty()) {
                FINALIZING.remove();
            }
        }
        return false;
    }

    /** Called after FrozenLib has placed the moved state and restored its block entity. */
    public static void finish(Level level, BlockPos position, PistonMovingBlockEntity entity) {
        if (level == null || level.isClientSide() || entity == null) {
            return;
        }

        PushMember member = ((PistonMovementMemberHolder) entity)
                .movableblockentities$getMovementMember();
        if (member == null) {
            return;
        }

        BlockPos destination = position.immutable();
        MoveSnapshot snapshot;

        synchronized (STATE_LOCK) {
            Map<UUID, Group> groups = GROUPS.get(level);
            if (member.group.completed || groups == null
                    || groups.get(member.group.id) != member.group || member.landed) {
                return;
            }

            member.landed = true;
            member.attached = false;
            snapshot = member.snapshot;
            member.snapshot = null;
        }

        boolean landingMatches = member.expectedState.equals(level.getBlockState(destination));
        if (snapshot != null) {
            if (landingMatches) {
                restoreScheduledTicks(level, destination, snapshot);
            } else if ("TRANSFER".equals(snapshot.tickMode)) {
                // A substituted/failed landing must not leave orphaned ticks at the source.
                removeSourceTicks(level, snapshot);
            }
        }

        List<PushMember> completedMembers = null;
        synchronized (STATE_LOCK) {
            Group group = member.group;
            if (group.isFullyLanded()) {
                group.completed = true;

                Map<BlockPos, PushMember> world = MOVING.get(level);
                if (world != null) {
                    for (PushMember groupMember : group.members.values()) {
                        world.remove(groupMember.destination, groupMember);
                    }
                    if (world.isEmpty()) {
                        MOVING.remove(level);
                    }
                }

                Map<UUID, Group> groups = GROUPS.get(level);
                if (groups != null) {
                    groups.remove(group.id, group);
                    if (groups.isEmpty()) {
                        GROUPS.remove(level);
                    }
                }
                completedMembers = new ArrayList<>(group.members.values());
            }
        }

        if (completedMembers != null) {
            // Re-run neighbor validation only after every destination is populated.
            for (PushMember completed : completedMembers) {
                PistonMovingBlockEntity movingEntity = completed.movingEntity;
                if (movingEntity != null) {
                    ((PistonMovementMemberHolder) movingEntity)
                            .movableblockentities$setMovementMember(null);
                }
                BlockState landedState = level.getBlockState(completed.destination);
                if (completed.expectedState.equals(landedState)) {
                    level.updateNeighborsAt(completed.destination, landedState.getBlock());
                }
            }
            member.group.clear();
        }
    }

    /** Persisted as part of each moving_piston block entity's normal save data. */
    public static void savePersistentData(PistonMovingBlockEntity entity, ValueOutput output) {
        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        PushMember member = holder.movableblockentities$getMovementMember();
        PersistentMovementData data = member == null
                ? holder.movableblockentities$getPersistedMovementData()
                : toPersistentData(member);

        output.discard(SAVE_KEY);
        if (data == null) {
            return;
        }

        ValueOutput saved = output.child(SAVE_KEY);
        saved.putLong("groupMost", data.groupId().getMostSignificantBits());
        saved.putLong("groupLeast", data.groupId().getLeastSignificantBits());
        saved.putInt("memberSequence", data.memberSequence());
        saved.putInt("memberCount", data.memberCount());
        saved.putInt("sourceX", data.source().getX());
        saved.putInt("sourceY", data.source().getY());
        saved.putInt("sourceZ", data.source().getZ());
        saved.putString("tickMode", data.tickMode());

        ValueOutput.ValueOutputList ticks = saved.childrenList("ticks");
        for (PersistedTick tick : data.ticks()) {
            ValueOutput tickOutput = ticks.addChild();
            tickOutput.putLong("triggerTick", tick.triggerTick());
            tickOutput.putInt("priority", tick.priority());
            tickOutput.putLong("subTickOrder", tick.subTickOrder());
        }
    }

    /** Read the group's UUID and tick snapshot before the block entity is attached to its level. */
    public static void loadPersistentData(PistonMovingBlockEntity entity, ValueInput input) {
        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        ValueInput saved = input.childOrEmpty(SAVE_KEY);

        long groupMost = saved.getLongOr("groupMost", 0L);
        long groupLeast = saved.getLongOr("groupLeast", 0L);
        int memberSequence = saved.getIntOr("memberSequence", -1);
        int memberCount = saved.getIntOr("memberCount", 0);
        if ((groupMost == 0L && groupLeast == 0L)
                || memberSequence < 0 || memberCount <= memberSequence) {
            holder.movableblockentities$setPersistedMovementData(null);
            return;
        }

        BlockPos source = new BlockPos(
                saved.getIntOr("sourceX", entity.getBlockPos().getX()),
                saved.getIntOr("sourceY", entity.getBlockPos().getY()),
                saved.getIntOr("sourceZ", entity.getBlockPos().getZ())
        );

        List<PersistedTick> ticks = new ArrayList<>();
        for (ValueInput tick : saved.childrenListOrEmpty("ticks")) {
            ticks.add(new PersistedTick(
                    tick.getLongOr("triggerTick", 0L),
                    tick.getIntOr("priority", TickPriority.NORMAL.getValue()),
                    tick.getLongOr("subTickOrder", 0L)
            ));
        }

        PersistentMovementData data = new PersistentMovementData(
                new UUID(groupMost, groupLeast),
                memberSequence,
                memberCount,
                source,
                saved.getStringOr("tickMode", ""),
                ticks
        );
        holder.movableblockentities$setPersistedMovementData(data);

        Level level = entity.getLevel();
        if (level != null && !level.isClientSide()) {
            register(level, entity);
        }
    }

    private static PersistentMovementData toPersistentData(PushMember member) {
        MoveSnapshot snapshot = member.snapshot;
        List<PersistedTick> ticks = snapshot == null
                ? List.of()
                : snapshot.scheduledTicks.stream()
                        .map(tick -> new PersistedTick(
                                tick.triggerTick(),
                                tick.priority().getValue(),
                                tick.subTickOrder()
                        ))
                        .toList();

        return new PersistentMovementData(
                member.identity.transactionId(),
                member.identity.sequence(),
                member.group.expectedMemberCount,
                member.source,
                snapshot == null ? "" : snapshot.tickMode,
                ticks
        );
    }

    private static MoveSnapshot snapshotFromData(PersistentMovementData data, Block movedBlock) {
        if (data.ticks().isEmpty()
                || !("TRANSFER".equals(data.tickMode()) || "DUPLICATE".equals(data.tickMode()))) {
            return null;
        }

        List<ScheduledTick<Block>> ticks = data.ticks().stream()
                .map(tick -> new ScheduledTick<>(
                        movedBlock,
                        data.source(),
                        tick.triggerTick(),
                        TickPriority.byValue(tick.priority()),
                        tick.subTickOrder()
                ))
                .toList();
        return new MoveSnapshot(data.source(), movedBlock, ticks, data.tickMode());
    }

    private static void restoreScheduledTicks(Level level, BlockPos destination, MoveSnapshot snapshot) {
        if (snapshot.scheduledTicks.isEmpty()
                || !("TRANSFER".equals(snapshot.tickMode) || "DUPLICATE".equals(snapshot.tickMode))) {
            return;
        }

        LevelChunkTicks<Block> destinationTicks = blockTicks(level, destination);
        if (destinationTicks == null) {
            return;
        }

        for (ScheduledTick<Block> tick : snapshot.scheduledTicks) {
            destinationTicks.schedule(new ScheduledTick<>(
                    tick.type(),
                    destination,
                    tick.triggerTick(),
                    tick.priority(),
                    tick.subTickOrder()
            ));
        }

        if ("TRANSFER".equals(snapshot.tickMode)) {
            removeSourceTicks(level, snapshot);
        }
    }

    private static void removeSourceTicks(Level level, MoveSnapshot snapshot) {
        LevelChunkTicks<Block> sourceTicks = blockTicks(level, snapshot.source);
        if (sourceTicks == null || snapshot.scheduledTicks.isEmpty()) {
            return;
        }
        Set<ScheduledTick<Block>> originals = Set.copyOf(snapshot.scheduledTicks);
        sourceTicks.removeIf(originals::contains);
    }

    private static LevelChunkTicks<Block> blockTicks(Level level, BlockPos position) {
        LevelChunk chunk = level.getChunkAt(position);
        TickContainerAccess<Block> access = chunk.getBlockTicks();
        if (access instanceof LevelChunkTicks<?> ticks) {
            @SuppressWarnings("unchecked")
            LevelChunkTicks<Block> blockTicks = (LevelChunkTicks<Block>) ticks;
            return blockTicks;
        }
        return null;
    }

    private static void discardUnattached(PushMember member) {
        member.snapshot = null;
        synchronized (STATE_LOCK) {
            member.group.remove(member);
        }
    }

    private static void removeGroup(Level level, Group group) {
        Map<UUID, Group> groups = GROUPS.get(level);
        if (groups != null) {
            groups.remove(group.id, group);
            if (groups.isEmpty()) {
                GROUPS.remove(level);
            }
        }
    }

    private static final class Operation {
        private final Level level;
        private final Group group;

        private Operation(Level level, Group group) {
            this.level = level;
            this.group = group;
        }
    }

    private static final class Group {
        private final UUID id;
        private final Map<Integer, PushMember> members = new LinkedHashMap<>();
        private final Map<BlockPos, PushMember> membersBySource = new HashMap<>();
        private final Map<BlockPos, PushMember> membersByDestination = new HashMap<>();
        private int expectedMemberCount;
        private boolean completed;

        private Group(UUID id) {
            this.id = id;
        }

        private boolean isFullyAttached() {
            if (expectedMemberCount <= 0 || members.size() != expectedMemberCount) {
                return false;
            }
            for (PushMember member : members.values()) {
                if (!member.attached || member.landed || member.movingEntity == null) {
                    return false;
                }
            }
            return true;
        }

        private boolean isFullyLanded() {
            if (expectedMemberCount <= 0 || members.size() != expectedMemberCount) {
                return false;
            }
            for (PushMember member : members.values()) {
                if (!member.landed) {
                    return false;
                }
            }
            return true;
        }

        private void remove(PushMember member) {
            members.remove(member.identity.sequence(), member);
            membersBySource.remove(member.source, member);
            membersByDestination.remove(member.destination, member);
        }

        private void clear() {
            members.clear();
            membersBySource.clear();
            membersByDestination.clear();
        }
    }

    /** Unique identity for one resolved block inside one piston transaction. */
    public record MemberIdentity(UUID transactionId, int sequence) {
    }

    public record PersistentMovementData(
            UUID groupId,
            int memberSequence,
            int memberCount,
            BlockPos source,
            String tickMode,
            List<PersistedTick> ticks
    ) {
        public PersistentMovementData {
            source = source.immutable();
            ticks = List.copyOf(ticks);
        }
    }

    public record PersistedTick(long triggerTick, int priority, long subTickOrder) {
    }

    public static final class PushMember {
        private final Group group;
        private final MemberIdentity identity;
        private final BlockPos source;
        private final BlockPos destination;
        private final BlockState expectedState;
        private MoveSnapshot snapshot;
        private PistonMovingBlockEntity movingEntity;
        private boolean attached;
        private boolean landed;

        private PushMember(
                Group group,
                MemberIdentity identity,
                BlockPos source,
                BlockPos destination,
                BlockState expectedState
        ) {
            this.group = group;
            this.identity = identity;
            this.source = source;
            this.destination = destination;
            this.expectedState = expectedState;
        }

        public MemberIdentity identity() {
            return identity;
        }

        public BlockPos source() {
            return source;
        }

        public BlockPos destination() {
            return destination;
        }
    }

    private record MoveSnapshot(
            BlockPos source,
            Block expectedBlock,
            List<ScheduledTick<Block>> scheduledTicks,
            String tickMode
    ) {
    }
}
