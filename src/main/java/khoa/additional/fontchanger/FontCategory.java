package khoa.additional.fontchanger;

/** The parts of the game that can each get their own font. */
public enum FontCategory {
	CHAT("chat", "Chat text"),
	INVENTORY("inventory", "Inventory text"),
	MENU("menu", "Menu text"),
	TOOLTIP("tooltip", "Tooltip text"),
	SCOREBOARD("scoreboard", "Scoreboard text"),
	TABLIST("tablist", "Tab list text"),
	TITLE("title", "Title / action bar"),
	BOSSBAR("bossbar", "Boss bar text");

	public final String key;
	public final String label;

	FontCategory(String key, String label) {
		this.key = key;
		this.label = label;
	}
}
