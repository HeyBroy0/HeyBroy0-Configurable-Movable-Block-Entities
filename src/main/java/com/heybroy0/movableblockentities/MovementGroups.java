package com.heybroy0.movableblockentities;

import com.heybroy0.movableblockentities.api.PistonMovingBlockEntityInvoker;
import com.heybroy0.movableblockentities.api.PistonMovementMemberHolder;
import com.heybroy0.movableblockentities.api.PistonMultiblockHandlers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks each resolver result as a saved piston push group.
 *
 * Push groups protect block survival until every member is delivered. They do
 * not force every member to land at the same time. Only encoded survival
 * companions (doors, beds, and tall double plants) are split into a temporary
 * two-member fast-landing group.
 */
public final class MovementGroups {
    private static final String SAVE_KEY = "movableblockentities_movement";
    private static final int MAX_SAVED_MEMBERS = 4092;
    private static final Object STATE_LOCK = new Object();

    private static final ThreadLocal<Deque<Operation>> OPERATIONS =
            ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Set<Group>> FAST_LANDING =
            ThreadLocal.withInitial(HashSet::new);

    /** Active moving entities indexed by their moving-piston position. */
    private static final Map<Level, Map<BlockPos, PushMember>> MOVING_BY_DESTINATION = new WeakHashMap<>();

    /**
     * Both the original source and destination are protected. Index by
     * dimension and position so the overwhelmingly common negative lookup is
     * lock-free and does not retain Level instances while chunks unload.
     * Candidate sets are concurrent because lookups happen outside STATE_LOCK;
     * member lifecycle transitions are still validated under STATE_LOCK.
     */
    private static final Map<PreservationKey, Set<PushMember>> PRESERVED_POSITIONS =
            new ConcurrentHashMap<>();

    /** Active push groups, including members which have already landed. */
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
                        discardUnattached(level, member);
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
            if (level != null && !level.isClientSide()) {
                completeAndRevalidate(level);
            }
        }
    }

    /**
     * Called while the resolver still exposes original source states.
     * Source/destination protection is installed before piston source
     * replacement can run survival checks.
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
        long captureTime = level.getGameTime();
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
                member.snapshot = snapshotScheduledTicks(level, source, movedState.getBlock(), tickMode, captureTime);
            }

            group.add(member);
            addPreservation(level, member);
        }

        group.expectedMemberCount = group.members.size();
        if (!group.members.isEmpty()) {
            synchronized (STATE_LOCK) {
                GROUPS.computeIfAbsent(level, ignored -> new HashMap<>()).put(group.id, group);
            }
        }
    }

    /**
     * Associates a resolved member with its moving-piston block entity.
     * TRANSFER ticks are removed from the source when the piston entity takes
     * ownership; their remaining delay is stored until the block is placed.
     */
    public static void register(Level level, PistonMovingBlockEntity entity) {
        if (level == null || level.isClientSide() || entity == null) {
            return;
        }

        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        PersistentMovementData persisted = holder.movableblockentities$getPersistedMovementData();
        PushMember alreadyAttached = holder.movableblockentities$getMovementMember();
        if (alreadyAttached != null) {
            if (persisted != null) {
                mergePersistedMemberData(level, entity, alreadyAttached, persisted);
            }
            return;
        }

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
            Map<BlockPos, PushMember> world =
                    MOVING_BY_DESTINATION.computeIfAbsent(level, ignored -> new HashMap<>());
            PushMember existing = world.get(destination);
            if (existing != null && existing != member && !existing.landed) {
                return;
            }

            member.movingEntity = entity;
            member.attached = true;
            holder.movableblockentities$setMovementMember(member);
            world.put(destination, member);
        }

        if (member.snapshot != null && "TRANSFER".equals(member.snapshot.tickMode)) {
            removeSourceTicks(level, member.snapshot);
        }
    }

    /**
     * A manifest can attach this entity before its private load callback runs.
     * Merge its own tick snapshot when that callback arrives instead of losing
     * the snapshot because another group member attached it first.
     */
    private static void mergePersistedMemberData(
            Level level,
            PistonMovingBlockEntity entity,
            PushMember member,
            PersistentMovementData data
    ) {
        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        if (!member.group.id.equals(data.groupId())
                || member.identity.sequence() != data.memberSequence()) {
            holder.movableblockentities$setPersistedMovementData(null);
            return;
        }

        MoveSnapshot restored = snapshotFromData(data, member.expectedState.getBlock());
        if (restored != null) {
            member.snapshot = restored;
        }
        // TRANSFER source ticks were removed when this moving entity first
        // registered. Re-clearing them during load can erase unrelated ticks
        // and requires touching a source chunk that may not be loaded.
        holder.movableblockentities$setPersistedMovementData(null);
    }

    /**
     * Rebuilds the complete push-group manifest from the metadata stored in a
     * moving-piston entity. This includes members which landed before the save,
     * so their survival exemptions survive a world reload as well.
     */
    private static void registerPersisted(
            Level level,
            PistonMovingBlockEntity entity,
            PersistentMovementData data
    ) {
        if (data.members().isEmpty()
                || data.members().size() > MAX_SAVED_MEMBERS
                || data.memberSequence() < 0
                || data.memberSequence() >= MAX_SAVED_MEMBERS) {
            return;
        }

        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        Group group;

        synchronized (STATE_LOCK) {
            Map<UUID, Group> groups = GROUPS.computeIfAbsent(level, ignored -> new HashMap<>());
            group = groups.computeIfAbsent(data.groupId(), Group::new);
            group.expectedMemberCount = Math.max(group.expectedMemberCount, data.members().size());

            for (PersistedMember savedMember : data.members()) {
                if (savedMember.sequence() < 0 || savedMember.sequence() >= MAX_SAVED_MEMBERS) {
                    continue;
                }

                BlockState expectedState = Block.stateById(savedMember.stateId());
                if (expectedState == null || expectedState.isAir()) {
                    continue;
                }

                PushMember member = group.members.get(savedMember.sequence());
                if (member == null) {
                    member = new PushMember(
                            group,
                            new MemberIdentity(data.groupId(), savedMember.sequence()),
                            savedMember.source(),
                            savedMember.destination(),
                            expectedState
                    );
                    group.add(member);
                }

                // A later save may know that this member has landed. Never
                // regress a landed member to moving because another entity has
                // an older copy of the same group's metadata.
                member.landed |= savedMember.landed();
                addPreservation(level, member);

                // Do not query destination chunks during BlockEntity.setLevel.
                // Other group members will attach themselves through their own
                // saved manifest as their chunks finish loading.
            }

            PushMember own = group.members.get(data.memberSequence());
            if (own == null || own.landed) {
                holder.movableblockentities$setPersistedMovementData(null);
                return;
            }

            if (own.movingEntity != null && own.movingEntity != entity) {
                return;
            }

            own.snapshot = snapshotFromData(data, own.expectedState.getBlock());
            own.movingEntity = entity;
            own.attached = true;
            holder.movableblockentities$setMovementMember(own);
            holder.movableblockentities$setPersistedMovementData(null);
            MOVING_BY_DESTINATION.computeIfAbsent(level, ignored -> new HashMap<>())
                    .put(own.destination, own);
        }

    }

    /**
     * Returns true for the moved block at either its original source or
     * destination, even if neighbour-shape updates have changed its state
     * properties. Support protection is tied to block identity, not a stale
     * pre-move shape snapshot.
     */
    public static boolean shouldPreserveMovingMember(Level level, BlockPos position, BlockState state) {
        Set<PushMember> candidates = PRESERVED_POSITIONS.get(
                new PreservationKey(level.dimension(), position)
        );
        if (candidates == null || candidates.isEmpty()) {
            return false;
        }

        // Only an exact source/destination candidate enters the lifecycle lock.
        // Ordinary block survival and shape updates remain a lock-free miss,
        // even while a piston group is active elsewhere in this dimension.
        synchronized (STATE_LOCK) {
            for (PushMember member : candidates) {
                if (!member.group.completed
                        && member.expectedState.getBlock() == state.getBlock()
                        && member.group.members.get(member.identity.sequence()) == member
                        && PRESERVED_POSITIONS.get(new PreservationKey(level.dimension(), position)) == candidates) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * A block reaches its normal finalTick independently. Only if it has a
     * registered survival companion still in flight do we detach those two
     * members into a new group and fast-land the companion with it.
     */
    public static boolean beforeFinalTick(PistonMovingBlockEntity entity) {
        if (entity == null || entity.getLevel() == null || entity.getLevel().isClientSide()) {
            return false;
        }

        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        PushMember own = holder.movableblockentities$getMovementMember();
        if (own == null || own.landed || own.group.completed || own.movingEntity != entity) {
            return false;
        }

        Group fastGroup;
        PushMember companion;
        synchronized (STATE_LOCK) {
            if (FAST_LANDING.get().contains(own.group)) {
                return false;
            }

            companion = findFastLandingCompanion(own);
            if (companion == null || companion.landed || !companion.attached
                    || companion.movingEntity == null) {
                return false;
            }

            fastGroup = splitIntoFastLandingGroup(entity.getLevel(), own, companion);
            if (fastGroup == null) {
                return false;
            }
        }

        Set<Group> guard = FAST_LANDING.get();
        if (!guard.add(fastGroup)) {
            return false;
        }

        try {
            ((PistonMovingBlockEntityInvoker) (Object) companion.movingEntity)
                    .movableblockentities$invokeFinalTick();
        } finally {
            guard.remove(fastGroup);
            if (guard.isEmpty()) {
                FAST_LANDING.remove();
            }
        }
        return false;
    }

    private static PushMember findFastLandingCompanion(PushMember own) {
        BlockPos companionSource =
                PistonMultiblockHandlers.fastLandingCompanionPosition(own.source, own.expectedState);
        if (companionSource == null) {
            return null;
        }

        // Only doors, beds, and tall double plants can require synchronized
        // landing. Resolve their exact encoded partner through the group's
        // source-position index instead of scanning every member.
        PushMember candidate = own.group.membersBySource.get(companionSource);
        if (candidate == null || candidate == own || candidate.landed || !candidate.attached) {
            return null;
        }

        return PistonMultiblockHandlers.isFastLandingCompanionPair(
                own.source, own.expectedState,
                candidate.source, candidate.expectedState
        ) ? candidate : null;
    }

    /**
     * Removes only the survival-dependent pair from its original movement
     * group. The remaining blocks keep their original group and piston timing.
     */
    private static Group splitIntoFastLandingGroup(
            Level level, PushMember first, PushMember second
    ) {
        Group previous = first.group;
        if (previous != second.group || previous.completed
                || previous.members.get(first.identity.sequence()) != first
                || previous.members.get(second.identity.sequence()) != second) {
            return null;
        }

        Group fastGroup = new Group(UUID.randomUUID());
        previous.remove(first);
        previous.remove(second);

        first.group = fastGroup;
        first.identity = new MemberIdentity(fastGroup.id, 0);
        second.group = fastGroup;
        second.identity = new MemberIdentity(fastGroup.id, 1);

        fastGroup.add(first);
        fastGroup.add(second);
        fastGroup.expectedMemberCount = 2;
        previous.expectedMemberCount = previous.members.size();

        Map<UUID, Group> groups = GROUPS.computeIfAbsent(level, ignored -> new HashMap<>());
        groups.put(fastGroup.id, fastGroup);
        if (previous.members.isEmpty()) {
            previous.completed = true;
            groups.remove(previous.id, previous);
        }
        return fastGroup;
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
                    || groups.get(member.group.id) != member.group || member.landed
                    || member.group.members.get(member.identity.sequence()) != member) {
                return;
            }

            member.landed = true;
            member.attached = false;
            snapshot = member.snapshot;
            member.snapshot = null;
            MOVING_BY_DESTINATION.computeIfPresent(level, (ignored, world) -> {
                world.remove(destination, member);
                return world.isEmpty() ? null : world;
            });
        }

        // Neighbor-shape resolution can legitimately change state properties
        // while retaining the same block. Scheduled ticks belong to the block,
        // not to the exact pre-move property combination.
        boolean landingMatches =
                level.getBlockState(destination).getBlock() == member.expectedState.getBlock();
        if (snapshot != null) {
            if (landingMatches) {
                restoreScheduledTicks(level, destination, snapshot);
            } else if ("TRANSFER".equals(snapshot.tickMode)) {
                removeSourceTicks(level, snapshot);
            }
        }

        completeAndRevalidate(level);
    }

    /**
     * Finalize fully-landed groups only after nearby piston transactions have
     * also landed. A different piston can still be moving a support block when
     * this group reaches its destination; revalidating immediately would make
     * rails, wires, and other support-dependent blocks drop before that support
     * arrives.
     */
    private static void completeAndRevalidate(Level level) {
        List<List<PushMember>> completedGroups = new ArrayList<>();
        synchronized (STATE_LOCK) {
            Map<UUID, Group> groups = GROUPS.get(level);
            if (groups == null || groups.isEmpty()) {
                return;
            }

            for (Group candidate : new ArrayList<>(groups.values())) {
                if (!candidate.isFullyLanded()
                        || hasAdjacentUnlandedMember(candidate, groups.values())) {
                    continue;
                }

                candidate.completed = true;
                groups.remove(candidate.id, candidate);
                for (PushMember member : candidate.members.values()) {
                    removePreservation(level, member);
                }
                completedGroups.add(new ArrayList<>(candidate.members.values()));
                candidate.clear();
            }

            if (groups.isEmpty()) {
                GROUPS.remove(level);
            }
        }

        for (List<PushMember> completedMembers : completedGroups) {
            for (PushMember completed : completedMembers) {
                PistonMovingBlockEntity movingEntity = completed.movingEntity;
                if (movingEntity != null) {
                    ((PistonMovementMemberHolder) movingEntity)
                            .movableblockentities$setMovementMember(null);
                }

                BlockState landedState = level.getBlockState(completed.destination);
                if (landedState.getBlock() == completed.expectedState.getBlock()) {
                    BlockState revalidated = Block.updateFromNeighbourShapes(
                            landedState, level, completed.destination
                    );
                    Block.updateOrDestroy(
                            landedState, revalidated, level, completed.destination, Block.UPDATE_ALL
                    );

                    BlockState afterRevalidation = level.getBlockState(completed.destination);
                    if (afterRevalidation.getBlock() == completed.expectedState.getBlock()) {
                        level.updateNeighborsAt(completed.destination, afterRevalidation.getBlock());
                    }
                }
            }
        }
    }

    private static boolean hasAdjacentUnlandedMember(Group completedGroup, Iterable<Group> groups) {
        for (Group otherGroup : groups) {
            if (otherGroup == completedGroup || otherGroup.completed) {
                continue;
            }

            for (PushMember moving : otherGroup.members.values()) {
                if (moving.landed) {
                    continue;
                }
                for (PushMember landed : completedGroup.members.values()) {
                    if (areAdjacentOrSame(landed.destination, moving.source)
                            || areAdjacentOrSame(landed.destination, moving.destination)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean areAdjacentOrSame(BlockPos first, BlockPos second) {
        return Math.abs(first.getX() - second.getX())
                + Math.abs(first.getY() - second.getY())
                + Math.abs(first.getZ() - second.getZ()) <= 1;
    }

    /** Persisted inside every moving-piston entity, including landed group members in its manifest. */
    public static void savePersistentData(PistonMovingBlockEntity entity, ValueOutput output) {
        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        PushMember member = holder.movableblockentities$getMovementMember();
        PersistentMovementData data = member == null
                ? holder.movableblockentities$getPersistedMovementData()
                : toPersistentData(member);

        output.discard(SAVE_KEY);
        if (data == null || data.members().isEmpty()) {
            return;
        }

        ValueOutput saved = output.child(SAVE_KEY);
        saved.putLong("groupMost", data.groupId().getMostSignificantBits());
        saved.putLong("groupLeast", data.groupId().getLeastSignificantBits());
        saved.putInt("memberSequence", data.memberSequence());
        saved.putInt("memberCount", data.members().size());
        saved.putInt("sourceX", data.source().getX());
        saved.putInt("sourceY", data.source().getY());
        saved.putInt("sourceZ", data.source().getZ());
        saved.putString("tickMode", data.tickMode());

        ValueOutput.ValueOutputList ticks = saved.childrenList("ticks");
        for (PersistedTick tick : data.ticks()) {
            ValueOutput tickOutput = ticks.addChild();
            tickOutput.putLong("remainingDelay", tick.remainingDelay());
            tickOutput.putInt("priority", tick.priority());
            tickOutput.putLong("subTickOrder", tick.subTickOrder());
        }

        ValueOutput.ValueOutputList members = saved.childrenList("members");
        for (PersistedMember groupMember : data.members()) {
            ValueOutput memberOutput = members.addChild();
            memberOutput.putInt("sequence", groupMember.sequence());
            memberOutput.putInt("sourceX", groupMember.source().getX());
            memberOutput.putInt("sourceY", groupMember.source().getY());
            memberOutput.putInt("sourceZ", groupMember.source().getZ());
            memberOutput.putInt("destinationX", groupMember.destination().getX());
            memberOutput.putInt("destinationY", groupMember.destination().getY());
            memberOutput.putInt("destinationZ", groupMember.destination().getZ());
            memberOutput.putInt("stateId", groupMember.stateId());
            memberOutput.putBoolean("landed", groupMember.landed());
        }
    }

    /** Loads the group manifest before the moving-piston entity is attached to its level. */
    public static void loadPersistentData(PistonMovingBlockEntity entity, ValueInput input) {
        PistonMovementMemberHolder holder = (PistonMovementMemberHolder) entity;
        ValueInput saved = input.childOrEmpty(SAVE_KEY);

        long groupMost = saved.getLongOr("groupMost", 0L);
        long groupLeast = saved.getLongOr("groupLeast", 0L);
        int memberSequence = saved.getIntOr("memberSequence", -1);
        int memberCount = saved.getIntOr("memberCount", 0);
        if ((groupMost == 0L && groupLeast == 0L)
                || memberSequence < 0 || memberSequence >= MAX_SAVED_MEMBERS
                || memberCount <= 0 || memberCount > MAX_SAVED_MEMBERS) {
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
                    tick.getLongOr("remainingDelay", 0L),
                    tick.getIntOr("priority", TickPriority.NORMAL.getValue()),
                    tick.getLongOr("subTickOrder", 0L)
            ));
        }

        List<PersistedMember> members = new ArrayList<>();
        for (ValueInput savedMember : saved.childrenListOrEmpty("members")) {
            members.add(new PersistedMember(
                    savedMember.getIntOr("sequence", -1),
                    new BlockPos(
                            savedMember.getIntOr("sourceX", 0),
                            savedMember.getIntOr("sourceY", 0),
                            savedMember.getIntOr("sourceZ", 0)
                    ),
                    new BlockPos(
                            savedMember.getIntOr("destinationX", 0),
                            savedMember.getIntOr("destinationY", 0),
                            savedMember.getIntOr("destinationZ", 0)
                    ),
                    savedMember.getIntOr("stateId", 0),
                    savedMember.getBooleanOr("landed", false)
            ));
        }

        if (members.size() != memberCount) {
            holder.movableblockentities$setPersistedMovementData(null);
            return;
        }

        holder.movableblockentities$setPersistedMovementData(new PersistentMovementData(
                new UUID(groupMost, groupLeast),
                memberSequence,
                source,
                saved.getStringOr("tickMode", ""),
                ticks,
                members
        ));

        Level level = entity.getLevel();
        if (level != null && !level.isClientSide()) {
            register(level, entity);
        }
    }

    private static PersistentMovementData toPersistentData(PushMember member) {
        MoveSnapshot snapshot = member.snapshot;
        List<PersistedTick> ticks = snapshot == null
                ? List.of()
                : snapshot.ticks.stream()
                        .map(tick -> new PersistedTick(
                                tick.remainingDelay(),
                                tick.priority().getValue(),
                                tick.subTickOrder()
                        ))
                        .toList();

        List<PersistedMember> members = member.group.members.values().stream()
                .map(groupMember -> new PersistedMember(
                        groupMember.identity.sequence(),
                        groupMember.source,
                        groupMember.destination,
                        Block.getId(groupMember.expectedState),
                        groupMember.landed
                ))
                .toList();

        return new PersistentMovementData(
                member.group.id,
                member.identity.sequence(),
                member.source,
                snapshot == null ? "" : snapshot.tickMode,
                ticks,
                members
        );
    }

    private static MoveSnapshot snapshotFromData(PersistentMovementData data, Block movedBlock) {
        if (data.ticks().isEmpty()
                || !("TRANSFER".equals(data.tickMode()) || "DUPLICATE".equals(data.tickMode()))) {
            return null;
        }

        List<MoveTick> ticks = data.ticks().stream()
                .map(tick -> new MoveTick(
                        Math.max(0L, tick.remainingDelay()),
                        TickPriority.byValue(tick.priority()),
                        tick.subTickOrder()
                ))
                .toList();
        return new MoveSnapshot(data.source(), movedBlock, ticks, data.tickMode());
    }

    private static MoveSnapshot snapshotScheduledTicks(
            Level level,
            BlockPos source,
            Block expectedBlock,
            String tickMode,
            long captureTime
    ) {
        LevelChunkTicks<Block> sourceTicks = blockTicks(level, source);
        if (sourceTicks == null) {
            return null;
        }

        List<MoveTick> ticks = sourceTicks.getAll()
                .filter(tick -> tick.pos().equals(source) && tick.type() == expectedBlock)
                .map(tick -> new MoveTick(
                        Math.max(0L, tick.triggerTick() - captureTime),
                        tick.priority(),
                        tick.subTickOrder()
                ))
                .toList();

        return ticks.isEmpty()
                ? null
                : new MoveSnapshot(source, expectedBlock, ticks, tickMode);
    }

    private static void restoreScheduledTicks(Level level, BlockPos destination, MoveSnapshot snapshot) {
        if (snapshot.ticks.isEmpty()
                || !("TRANSFER".equals(snapshot.tickMode) || "DUPLICATE".equals(snapshot.tickMode))) {
            return;
        }

        long arrivalTime = level.getGameTime();
        for (MoveTick tick : snapshot.ticks) {
            // Schedule through the level's active tick scheduler, not only the
            // destination chunk's pending-tick container.
            level.getBlockTicks().schedule(new ScheduledTick<>(
                    snapshot.expectedBlock,
                    destination,
                    arrivalTime + tick.remainingDelay(),
                    tick.priority(),
                    tick.subTickOrder()
            ));
        }
    }

    private static void removeSourceTicks(Level level, MoveSnapshot snapshot) {
        LevelChunkTicks<Block> sourceTicks = blockTicks(level, snapshot.source);
        if (sourceTicks != null) {
            sourceTicks.removeIf(tick -> tick.pos().equals(snapshot.source)
                    && tick.type() == snapshot.expectedBlock);
        }

        // Do not call LevelTicks.clearArea here: it removes every block's
        // pending tick in the cell, including a tick already restored by the
        // preceding member of this same piston push chain. The chunk container
        // removal above is type-specific and leaves unrelated ticks intact.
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

    private static void addPreservation(Level level, PushMember member) {
        synchronized (STATE_LOCK) {
            PRESERVED_POSITIONS.computeIfAbsent(
                    new PreservationKey(level.dimension(), member.source),
                    ignored -> ConcurrentHashMap.newKeySet()
            ).add(member);
            PRESERVED_POSITIONS.computeIfAbsent(
                    new PreservationKey(level.dimension(), member.destination),
                    ignored -> ConcurrentHashMap.newKeySet()
            ).add(member);
        }
    }

    private static void removePreservation(Level level, PushMember member) {
        removePreservedAt(new PreservationKey(level.dimension(), member.source), member);
        removePreservedAt(new PreservationKey(level.dimension(), member.destination), member);
    }

    private static void removePreservedAt(PreservationKey key, PushMember member) {
        Set<PushMember> members = PRESERVED_POSITIONS.get(key);
        if (members == null) {
            return;
        }
        members.remove(member);
        if (members.isEmpty()) {
            PRESERVED_POSITIONS.remove(key, members);
        }
    }

    private static void discardUnattached(Level level, PushMember member) {
        member.snapshot = null;
        synchronized (STATE_LOCK) {
            removePreservation(level, member);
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

    private record PreservationKey(ResourceKey<Level> dimension, BlockPos position) {
        private PreservationKey {
            position = position.immutable();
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

        private void add(PushMember member) {
            members.put(member.identity.sequence(), member);
            membersBySource.put(member.source, member);
            membersByDestination.put(member.destination, member);
        }

        private boolean isFullyLanded() {
            if (members.size() != expectedMemberCount || expectedMemberCount <= 0) {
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
            BlockPos source,
            String tickMode,
            List<PersistedTick> ticks,
            List<PersistedMember> members
    ) {
        public PersistentMovementData {
            source = source.immutable();
            ticks = List.copyOf(ticks);
            members = List.copyOf(members);
        }
    }

    public record PersistedTick(long remainingDelay, int priority, long subTickOrder) {
    }

    public record PersistedMember(
            int sequence,
            BlockPos source,
            BlockPos destination,
            int stateId,
            boolean landed
    ) {
        public PersistedMember {
            source = source.immutable();
            destination = destination.immutable();
        }
    }

    private record MoveTick(long remainingDelay, TickPriority priority, long subTickOrder) {
    }

    private record MoveSnapshot(
            BlockPos source,
            Block expectedBlock,
            List<MoveTick> ticks,
            String tickMode
    ) {
        private MoveSnapshot {
            source = source.immutable();
            ticks = List.copyOf(ticks);
        }
    }

    public static final class PushMember {
        private Group group;
        private MemberIdentity identity;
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
            this.source = source.immutable();
            this.destination = destination.immutable();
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
}
