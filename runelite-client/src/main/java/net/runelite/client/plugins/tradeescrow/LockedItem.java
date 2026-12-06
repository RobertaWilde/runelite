package net.runelite.client.plugins.tradeescrow;

import java.util.Objects;

/**
 * An item stack held by the escrow while a trade is in progress.
 */
public final class LockedItem
{
	private final int itemId;
	private final int quantity;

	public LockedItem(int itemId, int quantity)
	{
		if (itemId <= 0)
		{
			throw new IllegalArgumentException("itemId must be positive");
		}
		if (quantity <= 0)
		{
			throw new IllegalArgumentException("quantity must be positive");
		}

		this.itemId = itemId;
		this.quantity = quantity;
	}

	public int getItemId()
	{
		return itemId;
	}

	public int getQuantity()
	{
		return quantity;
	}

	@Override
	public boolean equals(Object o)
	{
		if (this == o)
		{
			return true;
		}
		if (!(o instanceof LockedItem))
		{
			return false;
		}
		LockedItem other = (LockedItem) o;
		return itemId == other.itemId && quantity == other.quantity;
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(itemId, quantity);
	}

	@Override
	public String toString()
	{
		return "LockedItem{" +
			"itemId=" + itemId +
			", quantity=" + quantity +
			'}';
	}
}
