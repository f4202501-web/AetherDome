package com.aetherdome;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.UUID;

public class AetherDomeMod implements ModInitializer {
    public static final String MOD_ID = "aetherdome";
    public static final Block[] DOME_BLOCKS = new Block[8];
    public static final Item[] DOMAIN_SEALS = new Item[8];

    public record TechPayload(boolean isTechG) implements CustomPacketPayload {
        public static final Type<TechPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MOD_ID, "tech_use"));
        public static final StreamCodec<FriendlyByteBuf, TechPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, TechPayload::isTechG, TechPayload::new
        );
        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static class DomainSealItem extends Item {
        public final int domainType;

        public DomainSealItem(Properties props, int domainType) {
            super(props);
            this.domainType = domainType;
        }

        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (!level.isClientSide() && player instanceof ServerPlayer sp) {
                if (!isBoundTo(stack, sp.getUUID())) {
                    sp.displayClientMessage(Component.literal("§cЭта Печать запечатана для другого владельца!"), true);
                    return InteractionResult.FAIL;
                }
                DomainManager.toggleDomain(sp, domainType);
            }
            return InteractionResult.SUCCESS;
        }

        public static boolean isBoundTo(ItemStack stack, UUID playerId) {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null) return false;
            CompoundTag tag = data.copyTag();
            return tag.contains("BoundOwner") && tag.getString("BoundOwner").orElse("").equals(playerId.toString());
        }
    }

    @Override
    public void onInitialize() {
        for (int i = 0; i < 8; i++) {
            int num = i + 1;
            Identifier bId = Identifier.fromNamespaceAndPath(MOD_ID, "dome_block_" + num);
            ResourceKey<Block> bKey = ResourceKey.create(Registries.BLOCK, bId);
            Block block = new Block(BlockBehaviour.Properties.of()
                .setId(bKey)
                .strength(-1.0f, 3600000.0f)
                .noLootTable()
                .sound(SoundType.AMETHYST)
                .lightLevel(s -> 9));
            DOME_BLOCKS[i] = Registry.register(BuiltInRegistries.BLOCK, bId, block);

            Identifier iId = Identifier.fromNamespaceAndPath(MOD_ID, "domain_seal_" + num);
            ResourceKey<Item> iKey = ResourceKey.create(Registries.ITEM, iId);
            Item item = new DomainSealItem(new Item.Properties().setId(iKey).stacksTo(1), num);
            DOMAIN_SEALS[i] = Registry.register(BuiltInRegistries.ITEM, iId, item);
        }

        PayloadTypeRegistry.playC2S().register(TechPayload.TYPE, TechPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(TechPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            context.server().execute(() -> {
                ItemStack main = player.getMainHandItem();
                ItemStack off = player.getOffhandItem();
                DomainSealItem seal = null;
                ItemStack activeStack = ItemStack.EMPTY;

                if (main.getItem() instanceof DomainSealItem s) { seal = s; activeStack = main; }
                else if (off.getItem() instanceof DomainSealItem s) { seal = s; activeStack = off; }

                if (seal != null && DomainSealItem.isBoundTo(activeStack, player.getUUID())) {
                    DomainManager.triggerTechnique(player, seal.domainType, payload.isTechG());
                }
            });
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("aetherdome_grant")
                .requires(Commands.hasPermission(Commands.LEVEL_OWNERS))
                .then(Commands.argument("target", EntityArgument.player())
                    .then(Commands.argument("type", IntegerArgumentType.integer(1, 8))
                        .executes(ctx -> {
                            ServerPlayer target = EntityArgument.getPlayer(ctx, "target");
                            int type = IntegerArgumentType.getInteger(ctx, "type");

                            ItemStack sealStack = new ItemStack(DOMAIN_SEALS[type - 1]);
                            CompoundTag tag = new CompoundTag();
                            tag.putString("BoundOwner", target.getUUID().toString());
                            sealStack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                            sealStack.set(DataComponents.CUSTOM_NAME, Component.literal("§d§l" + DomainManager.getDomainTitle(type) + " §8[" + target.getName().getString() + "]"));

                            target.getInventory().add(sealStack);
                            ctx.getSource().sendSuccess(() -> Component.literal("§aВыдана Печать #" + type + " игроку " + target.getName().getString()), true);
                            target.displayClientMessage(Component.literal("§dВам дарована сила Территории: §f" + DomainManager.getDomainTitle(type)), false);
                            return 1;
                        }))));
        });

        // Запрещаем ломать блоки активного купола
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> !DomainManager.isProtected(pos));

        ServerTickEvents.END_SERVER_TICK.register(DomainManager::tickServer);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (DomainManager.ActiveDomain dom : DomainManager.DOMAINS.values()) {
                DomainManager.collapseDomain(dom);
            }
            DomainManager.DOMAINS.clear();
        });
    }
}
