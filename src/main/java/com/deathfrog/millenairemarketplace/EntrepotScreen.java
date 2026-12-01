package com.deathfrog.millenairemarketplace;

import java.util.List;

import javax.annotation.Nonnull;

import org.millenaire.client.gui.AbstractMillenaireScreen;
import org.millenaire.client.gui.PanelRenderHelper;
import org.millenaire.client.gui.TravelBookNavHelper;
import org.millenaire.village.panel.PanelContent;
import org.millenaire.village.panel.PanelLine;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Displays an Entrepot's statistics, needs, and surplus as independently paginated tabs. */
public final class EntrepotScreen extends AbstractMillenaireScreen
{
    private static final int PARCHMENT_WIDTH = 204;
    private static final int PARCHMENT_HEIGHT = 220;
    private static final int TAB_WIDTH = 48;
    private static final int TAB_HEIGHT = 16;
    private static final int TAB_START_X = 29;
    private static final int CONTENT_HORIZONTAL_MARGIN = 10;
    private static final int TEXT_WIDTH = PARCHMENT_WIDTH - CONTENT_HORIZONTAL_MARGIN * 2;
    private final List<PanelContent> tabContents;
    private final int[] tabPages = new int[Tab.values().length];
    private List<PanelLine> wrappedLines = List.of();
    private List<String> titleRows = List.of();
    private Button[] tabButtons = new Button[Tab.values().length];
    private int linesPerPage;
    private Tab selectedTab = Tab.STATS;

    private EntrepotScreen(EntrepotScreenPayload payload)
    {
        this(List.of(payload.stats().toContent(), payload.needs().toContent(), payload.surplus().toContent()));
    }

    private EntrepotScreen(List<PanelContent> tabContents)
    {
        super(resolveTitle(tabContents.get(Tab.STATS.ordinal())));
        this.tabContents = tabContents;
    }

    static void open(EntrepotScreenPayload payload)
    {
        Minecraft.getInstance().setScreen(new EntrepotScreen(payload));
    }

    /** Initializes tab, navigation, and pagination controls for the current window size. */
    @SuppressWarnings("null")
    @Override
    protected void init()
    {
        super.init();
        int left = (width - PARCHMENT_WIDTH) / 2;
        int top = (height - PARCHMENT_HEIGHT) / 2;
        PanelContent content = selectedContent();
        String[] titleArguments = content.titleArgs();
        String titleArgument = titleArguments != null && titleArguments.length > 0 ? titleArguments[0] : null;
        titleRows = titleRows(resolveTitle(content), titleArgument, PARCHMENT_WIDTH);
        linesPerPage = computeMaxLinesPerPage(PARCHMENT_HEIGHT - titleExtraHeight(titleRows));
        rebuildPagination();
        initPaginationButtons(left, top, PARCHMENT_WIDTH, PARCHMENT_HEIGHT, TAB_HEIGHT, true);
        addTravelBookButton(left, top, PARCHMENT_WIDTH, button -> TravelBookNavHelper.openHome(this));

        Button helpButton = Button.builder(Component.translatable("gui.millenaire.common.help_btn"),
            button -> TravelBookNavHelper.openHelp(this))
            .bounds(left + 1, top + 1, TAB_HEIGHT, TAB_HEIGHT)
            .build();
        addRenderableWidget(helpButton);

        for (Tab tab : Tab.values())
        {
            int tabX = left + TAB_START_X + tab.ordinal() * TAB_WIDTH;
            Button tabButton = Button.builder(Component.translatable(tab.translationKey),
                button -> selectTab(tab))
                .bounds(tabX, top + 1, TAB_WIDTH, TAB_HEIGHT)
                .build();

            if (tabButton == null) continue;

            tabButtons[tab.ordinal()] = tabButton;
            addRenderableWidget(tabButton);
        }
        updateTabButtons();
        updatePaginationButtons();
    }

    /**
     * Renders the selected tab on Millenaire's standard parchment background.
     *
     * @param graphics drawing context
     * @param mouseX mouse x-coordinate
     * @param mouseY mouse y-coordinate
     * @param partialTick partial frame time
     */
    @Override
    public void render(@Nonnull GuiGraphics graphics, int mouseX, int mouseY, float partialTick)
    {
        graphics.fill(0, 0, width, height, 0x60000000);
        int left = (width - PARCHMENT_WIDTH) / 2;
        int top = (height - PARCHMENT_HEIGHT) / 2;
        PanelRenderHelper.renderTexturedBackground(graphics, PanelRenderHelper.PANEL_TEXTURE, left, top,
            PARCHMENT_WIDTH, PARCHMENT_HEIGHT);
        int contentTop = renderWrappedParchmentHeader(graphics, titleRows, left, top, PARCHMENT_WIDTH);
        int firstLine = currentPage * linesPerPage;
        PanelRenderHelper.renderPanelLines(graphics, font, wrappedLines, left + CONTENT_HORIZONTAL_MARGIN, contentTop,
            TEXT_WIDTH, firstLine, linesPerPage, mouseX, mouseY);
        renderPageCounter(graphics, left, top, PARCHMENT_WIDTH, PARCHMENT_HEIGHT);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    /** Saves the selected tab's page whenever the pagination controls change it. */
    @Override
    protected void onPageChanged()
    {
        super.onPageChanged();
        tabPages[selectedTab.ordinal()] = currentPage;
    }

    /**
     * Changes pages when the mouse wheel is scrolled over the Entrepot parchment.
     *
     * @param mouseX mouse x-coordinate
     * @param mouseY mouse y-coordinate
     * @param scrollX horizontal scroll amount
     * @param scrollY vertical scroll amount
     * @return {@code true} when the wheel changed the current page
     */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY)
    {
        int left = (width - PARCHMENT_WIDTH) / 2;
        int top = (height - PARCHMENT_HEIGHT) / 2;
        boolean overParchment = mouseX >= left && mouseX < left + PARCHMENT_WIDTH
            && mouseY >= top && mouseY < top + PARCHMENT_HEIGHT;
        if (!overParchment || scrollY == 0.0D)
        {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }

        int requestedPage = scrollY > 0.0D ? currentPage - 1 : currentPage + 1;
        int newPage = Math.max(0, Math.min(requestedPage, totalPages - 1));
        if (newPage == currentPage)
        {
            return false;
        }

        currentPage = newPage;
        onPageChanged();
        return true;
    }

    private void selectTab(Tab tab)
    {
        if (selectedTab == tab)
        {
            return;
        }
        tabPages[selectedTab.ordinal()] = currentPage;
        selectedTab = tab;
        rebuildPagination();
        updateTabButtons();
        updatePaginationButtons();
    }

    private void rebuildPagination()
    {
        wrappedLines = wrapLines(selectedContent().lines(), TEXT_WIDTH);
        totalPages = PanelRenderHelper.computePageCount(wrappedLines.size(), linesPerPage);
        currentPage = Math.min(tabPages[selectedTab.ordinal()], totalPages - 1);
        tabPages[selectedTab.ordinal()] = currentPage;
    }

    private void updateTabButtons()
    {
        for (Tab tab : Tab.values())
        {
            tabButtons[tab.ordinal()].active = tab != selectedTab;
        }
    }

    private PanelContent selectedContent()
    {
        return tabContents.get(selectedTab.ordinal());
    }

    private static Component resolveTitle(PanelContent content)
    {
        if (!content.titleTranslatable())
        {
            return Component.literal(content.title() + "");
        }
        String[] arguments = content.titleArgs();
        return arguments == null ? Component.translatable(content.title() + "")
            : Component.translatable(content.title() + "", (Object[]) arguments);
    }

    private enum Tab
    {
        STATS("gui.millenairemarketplace.entrepot.stats"),
        NEEDS("gui.millenairemarketplace.entrepot.needs"),
        SURPLUS("gui.millenairemarketplace.entrepot.surplus");

        private final String translationKey;

        Tab(String translationKey)
        {
            this.translationKey = translationKey;
        }
    }
}
