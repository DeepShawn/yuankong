package com.aicode.lancmd

import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector

/** Tool models store ImageVectors. Materialize each Miuix symbol only when used. */
internal object AppIcons {
    val Home by lazy { MiuixIcons.Symbol.HomeFill.toImageVector() }
    val Terminal by lazy { MiuixIcons.Symbol.Keyboard.toImageVector() }
    val Grid by lazy { MiuixIcons.Symbol.GridView.toImageVector() }
    val Camera by lazy { MiuixIcons.Symbol.Camera.toImageVector() }
    val ChevronLeft by lazy { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val ChevronRight by lazy { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    val ChevronDown by lazy { MiuixIcons.Symbol.Down.toImageVector() }
    val ChevronUp by lazy { MiuixIcons.Symbol.Up.toImageVector() }
    val Clock by lazy { MiuixIcons.Symbol.Clock.toImageVector() }
    val Download by lazy { MiuixIcons.Symbol.Download.toImageVector() }
    val Expand by lazy { MiuixIcons.Symbol.FullScreen.toImageVector() }
    val Collapse by lazy { MiuixIcons.Symbol.ZoomOutWindow.toImageVector() }
    val File by lazy { MiuixIcons.Symbol.File.toImageVector() }
    val Folder by lazy { MiuixIcons.Symbol.Folder.toImageVector() }
    val Globe by lazy { MiuixIcons.Symbol.WebProtection.toImageVector() }
    val History by lazy { MiuixIcons.Symbol.BrowsingHistory.toImageVector() }
    val Key by lazy { MiuixIcons.Symbol.Key.toImageVector() }
    val Layers by lazy { MiuixIcons.Symbol.Layers.toImageVector() }
    val List by lazy { MiuixIcons.Symbol.ListView.toImageVector() }
    val Lock by lazy { MiuixIcons.Symbol.Lock.toImageVector() }
    val MessageCircle by lazy { MiuixIcons.Symbol.Messages.toImageVector() }
    val More by lazy { MiuixIcons.Symbol.More.toImageVector() }
    val Package by lazy { MiuixIcons.Symbol.FilePackage.toImageVector() }
    val Paste by lazy { MiuixIcons.Symbol.Paste.toImageVector() }
    val Refresh by lazy { MiuixIcons.Symbol.Refresh.toImageVector() }
    val Search by lazy { MiuixIcons.Symbol.Search.toImageVector() }
    val Settings by lazy { MiuixIcons.Symbol.Settings.toImageVector() }
    val Sidebar by lazy { MiuixIcons.Symbol.Computer.toImageVector() }
    val Sliders by lazy { MiuixIcons.Symbol.Filter.toImageVector() }
    val Video by lazy { MiuixIcons.Symbol.Video.toImageVector() }
    val Volume by lazy { MiuixIcons.Symbol.VolumeHigh.toImageVector() }
    val Wifi by lazy { MiuixIcons.Symbol.NetworkControl.toImageVector() }
    val Help by lazy { MiuixIcons.Symbol.Help.toImageVector() }
    val Info by lazy { MiuixIcons.Symbol.Info.toImageVector() }
    val ShieldCheck by lazy { MiuixIcons.Symbol.SecurityCheck.toImageVector() }
    val Book by lazy { MiuixIcons.Symbol.Book.toImageVector() }
    val Trash by lazy { MiuixIcons.Symbol.Delete.toImageVector() }
    val Upload by lazy { MiuixIcons.Symbol.UploadCloud.toImageVector() }
    val Star by lazy { MiuixIcons.Symbol.Star.toImageVector() }
    val StarFill by lazy { MiuixIcons.Symbol.StarFill.toImageVector() }
}
