package com.teamlifebind.clientui;

import com.teamlifebind.clientui.mixin.ArchiveCreativeAccess;
import com.teamlifebind.clientui.mixin.ArchiveMerchantAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.enchantment.Enchantment;
import java.util.*;

/** Controls that stock screens draw as hit regions instead of registering widgets. */
final class ArchiveSpecials {
    enum HudEditorAction { INSTANCE;
        void activate(){var mc=Minecraft.getInstance();if(mc.level!=null)mc.gui.setScreen(new HudEditorScreen(mc.gui.screen()));}
    }
    record AdvancementEntry(Screen owner,net.minecraft.advancements.AdvancementHolder holder){
        ItemStack icon(){return holder.value().display().map(d->d.icon().create()).orElse(ItemStack.EMPTY);}
    }
    record CreativeTab(CreativeModeInventoryScreen owner, CreativeModeTab tab) {
        boolean selected() { return ArchiveCreativeAccess.tlb$selectedTab() == tab; }
        void activate() {
            if (Minecraft.getInstance().gui.screen() == owner)
                ((ArchiveCreativeAccess) owner).tlb$tab(tab);
        }
    }
    record Choice(Screen owner,int index,String label,String detail,ItemStack icon,boolean available){
        @Override public boolean equals(Object other){return other instanceof Choice c&&c.owner==owner&&c.index==index;}
        @Override public int hashCode(){return System.identityHashCode(owner)*31+index;}
        void activate(){
            var mc=Minecraft.getInstance();if(mc.gui.screen()!=owner||mc.player==null||!(owner instanceof MenuAccess<?> access)||mc.player.containerMenu!=access.getMenu())return;
            var menu=access.getMenu();
            if(menu instanceof MerchantMenu trade&&owner instanceof MerchantScreen){
                if(index<0||index>=trade.getOffers().size()||trade.getOffers().get(index).isOutOfStock())return;
                ((ArchiveMerchantAccess)owner).tlb$offer(index);
            }else if(mc.gameMode!=null&&menu.clickMenuButton(mc.player,index))mc.gameMode.handleInventoryButtonClick(menu.containerId,index);
        }
    }
    static void append(Screen owner,List<ArchiveModel.Control> result){
        if (owner instanceof CreativeModeInventoryScreen creative) {
            result.clear();
            for (var tab : CreativeModeTabs.tabs()) {
                if (tab.shouldDisplay() && tab.getType() != CreativeModeTab.Type.SEARCH)
                    result.add(new ArchiveModel.Control(new CreativeTab(creative, tab), null,
                        "choice", tab.getDisplayName().getString(), "", true));
            }
            return;
        }
        ArchiveGameModes.append(owner,result);
        if(owner instanceof net.minecraft.client.gui.screens.PauseScreen&&Minecraft.getInstance().level!=null)
            result.add(new ArchiveModel.Control(HudEditorAction.INSTANCE,null,"action",ArchiveTheme.tr("editor.title"),ArchiveTheme.tr("editor.hint"),true));
        if(owner instanceof net.minecraft.client.gui.screens.advancements.AdvancementsScreen&&Minecraft.getInstance().getConnection()!=null){
            var advancements=Minecraft.getInstance().getConnection().getAdvancements();
            for(var entry:advancements.tree().nodes())entry.advancement().display().ifPresent(display->{
                var progress=advancements.progress().get(entry.holder());
                String state=progress==null?"0%":Math.round(progress.getPercent()*100)+"%";
                String parent=entry.parent()==null?"":entry.parent().advancement().display().map(d->d.title().getString()+" › ").orElse("");
                result.add(new ArchiveModel.Control(new AdvancementEntry(owner,entry.holder()),null,"achievement",display.title().getString(),parent+state+"\n"+display.description().getString(),true));
            });
        }
        if(owner instanceof AbstractSignEditScreen){
            int line = 1;
            for(int i=0;i<result.size();i++){
                var control = result.get(i);
                if(control.source() instanceof net.minecraft.client.gui.components.EditBox)
                    result.set(i,new ArchiveModel.Control(control.source(),control.list(),"input",ArchiveTheme.tr("control.line",line++),"",control.active()));
            }
        }
        if(!(owner instanceof MenuAccess<?> access))return;
        var menu=access.getMenu();
        if(menu instanceof MerchantMenu trade){
            result.removeIf(c->c.source().getClass().getSimpleName().equals("TradeOfferButton"));
            for(int i=0;i<trade.getOffers().size();i++){
                var offer=trade.getOffers().get(i);var output=offer.getResult();var cost=offer.getCostA();
                String detail=cost.getCount()+" × "+cost.getHoverName().getString();
                if(!offer.getCostB().isEmpty())detail+=" + "+offer.getCostB().getCount()+" × "+offer.getCostB().getHoverName().getString();
                add(result,new Choice(owner,i,output.getHoverName().getString(),detail,output,!offer.isOutOfStock()));
            }
        }else if(menu instanceof EnchantmentMenu enchant){
            var mc = Minecraft.getInstance();
            var registry = mc.level == null ? null : mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            for (int i = 0; i < enchant.costs.length; i++) {
                int required = enchant.costs[i], level = enchant.levelClue[i];
                var clue = registry == null || enchant.enchantClue[i] < 0 ? Optional.<net.minecraft.core.Holder<Enchantment>>empty()
                        : registry.get(enchant.enchantClue[i]);
                String label = clue.isPresent() && level > 0 ? Enchantment.getFullname(clue.get(), level).getString()
                        : ArchiveTheme.tr("control.enchant", i + 1);
                boolean available = required > 0 && mc.player != null && (mc.player.hasInfiniteMaterials()
                        || enchant.getGoldCount() >= i + 1 && mc.player.experienceLevel >= Math.max(required, i + 1));
                add(result, new Choice(owner, i, label, ArchiveTheme.tr("control.level", required), ItemStack.EMPTY, available));
            }
        }else if(menu instanceof StonecutterMenu cutter){
            var mc=Minecraft.getInstance();var recipes=cutter.getVisibleRecipes().entries();
            for(int i=0;i<recipes.size();i++){
                ItemStack icon=mc.level==null?ItemStack.EMPTY:recipes.get(i).recipe().optionDisplay().resolveForFirstStack(SlotDisplayContext.fromLevel(mc.level));
                add(result,new Choice(owner,i,icon.isEmpty()?ArchiveTheme.tr("control.recipe",i+1):icon.getHoverName().getString(),"",icon,cutter.hasInputItem()));
            }
        }else if(menu instanceof LoomMenu loom){
            var patterns=loom.getSelectablePatterns();for(int i=0;i<patterns.size();i++){
                var pattern=patterns.get(i).value();String key=pattern.translationKey()+".black",name=Component.translatable(key).getString();
                if(name.equals(key))name=pattern.assetId().getPath().replace('_',' ');
                add(result,new Choice(owner,i,name,ArchiveTheme.tr("control.pattern"),ItemStack.EMPTY,true));
            }
        }
    }
    private static void add(List<ArchiveModel.Control> result,Choice choice){result.add(new ArchiveModel.Control(choice,null,"choice",choice.label(),choice.detail(),choice.available()));}
}
