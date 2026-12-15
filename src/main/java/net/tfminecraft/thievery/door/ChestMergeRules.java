package net.tfminecraft.thievery.door;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Chest;
import org.bukkit.entity.Player;

import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.OwnerIdentity;

public final class ChestMergeRules {

    private ChestMergeRules() {}

    /**
     * Whether a player may place a chest onto this one. A guild's or faction's chest takes one from any member,
     * and not from someone who only is on record for it. A PUBLIC chest takes one from its owner's faction. Any
     * other chest needs exactly the owner the new one would get. Unowned chests are open to all.
     */
    public static boolean mayAttach(Player player, LockOwner placer, Lock neighbour) {
        if (!neighbour.owned()) {
            return true;
        }
        if (neighbour.communal()) {
            return neighbour.canAccess(player);
        }
        return neighbour.owner().equals(placer) || neighbour.state() == LockState.PUBLIC
                && neighbour.owner().isCharacter() && OwnerIdentity.currentCharacter(player)
                        .filter(character -> LockAccess.sameFaction(character, neighbour.owner().id())).isPresent();
    }

    /** The block a chest joins, from its shape as it is placed, or null when it stands alone. */
    static Location joinedHalf(Block placed) {
        if (!(placed.getBlockData() instanceof Chest chest) || chest.getType() == Chest.Type.SINGLE) {
            return null;
        }
        boolean left = chest.getType() == Chest.Type.LEFT;
        BlockFace partner = switch (chest.getFacing()) {
            case NORTH -> left ? BlockFace.EAST : BlockFace.WEST;
            case EAST -> left ? BlockFace.SOUTH : BlockFace.NORTH;
            case SOUTH -> left ? BlockFace.WEST : BlockFace.EAST;
            default -> left ? BlockFace.NORTH : BlockFace.SOUTH;
        };
        return placed.getRelative(partner).getLocation();
    }
}
