import AVFoundation
import MediaPlayer
import NaturalLanguage
import SwiftUI

/// Reads the book aloud, sentence by sentence, also with the screen locked.
@MainActor
final class Speech: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    enum State { case idle, speaking, paused }
    @Published private(set) var state = State.idle
    private unowned let reader: Reader
    private let synth = AVSpeechSynthesizer()
    private var unit = 0
    private var list: [Sentence] = []
    private var index = 0
    private var ahead: [Int: [Sentence]] = [:]   // the next chapters, fetched while the app is in front
    private var current: AVSpeechUtterance?
    private var voice: AVSpeechSynthesisVoice?

    init(_ reader: Reader) { self.reader = reader; super.init(); synth.delegate = self }

    static func voices(_ language: String) -> [AVSpeechSynthesisVoice] {
        AVSpeechSynthesisVoice.speechVoices().filter { $0.language.lowercased().hasPrefix(language.lowercased()) }.sorted { ($0.quality.rawValue, $1.name) > ($1.quality.rawValue, $0.name) }
    }

    func start(from offset: Int? = nil) {
        stop()
        unit = reader.engine.unit
        let at = offset ?? reader.engine.offset
        state = .speaking
        Task {
            list = (await reader.engine.sentences(unit)).filter { $0.e > at }
            index = 0
            var skipped = 0
            while list.isEmpty, skipped < 6, unit + 1 < reader.engine.units { unit += 1; skipped += 1; list = await reader.engine.sentences(unit) }
            guard state == .speaking else { return }
            guard !list.isEmpty else { stop(); reader.store.say(L("Buradan sonra okunacak metin bulunamadı", "There's no text to read after this point", "No hay texto que leer a partir de este punto")); return }
            pickVoice()
            guard voice != nil else { stop(); reader.store.say(L("Bu dil için ses yok. Ayarlar ▸ Erişilebilirlik ▸ Sesli İçerik’ten indirebilirsin.", "No voice for this language. You can download one in Settings ▸ Accessibility ▸ Spoken Content.", "No hay voz para este idioma. Puedes descargar una en Ajustes ▸ Accesibilidad ▸ Contenido leído.")); return }
            do {
                try AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
                try AVAudioSession.sharedInstance().setActive(true)
            } catch { stop(); reader.store.say(L("Ses açılamadı", "The audio couldn't be started", "No se pudo iniciar el audio")); return }
            remote(true)
            speak(); fetchAhead()
        }
    }

    private func pickVoice() {
        var lang = String(reader.info.language.prefix(2)).lowercased()
        if lang.isEmpty {
            let r = NLLanguageRecognizer(); r.processString(list.prefix(20).map(\.t).joined(separator: " "))
            lang = r.dominantLanguage?.rawValue ?? L("tr", "en", "es")
        }
        let all = Speech.voices(lang)
        voice = all.first { $0.identifier == reader.store.settings?.iosVoice } ?? AVSpeechSynthesisVoice(language: lang == "tr" ? "tr-TR" : lang == "en" ? "en-US" : lang) ?? all.first
    }

    private func fetchAhead() {
        let u = unit
        Task { for k in 1...3 where u + k < reader.engine.units && ahead[u + k] == nil { ahead[u + k] = await reader.engine.sentences(u + k) } }
    }

    private func speak() {
        guard state == .speaking else { return }
        guard index < list.count else { return nextUnit() }
        let s = list[index]
        let u = AVSpeechUtterance(string: s.t)
        u.voice = voice
        // the shared setting is a factor (1 = normal); the system's own scale has its normal speed at 0.5
        u.rate = min(max(AVSpeechUtteranceDefaultSpeechRate * Float(pow(reader.store.settings?.speechRate ?? 1, 0.6)), 0.2), 0.68)
        current = u
        reader.engine.speak(s, unit: unit)
        synth.speak(u)
    }

    private func nextUnit() {
        Task {
            var n = unit + 1, tries = 0
            while n < reader.engine.units, tries < 8 {
                let l: [Sentence]
                if let kept = ahead[n] { l = kept } else { l = await reader.engine.sentences(n) }
                ahead[n] = nil
                if !l.isEmpty { guard state == .speaking else { return }; unit = n; list = l; index = 0; speak(); fetchAhead(); return }
                n += 1; tries += 1
            }
            stop(); reader.store.say(L("Sesli okuma bitti", "Finished reading aloud", "Terminó la lectura en voz alta"))
        }
    }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish u: AVSpeechUtterance) {
        Task { @MainActor in guard u === self.current, self.state == .speaking else { return }; self.index += 1; self.speak() }
    }

    func toggle() {
        switch state {
        case .idle: start()
        case .speaking: synth.pauseSpeaking(at: .word); state = .paused
        case .paused: state = .speaking; if synth.isPaused { synth.continueSpeaking() } else { speak() }
        }
    }
    func skip(_ step: Int) {
        guard state != .idle else { return }
        index = min(max(index + step, 0), list.count)
        restart()
    }
    /// Says the current sentence again, for example with a new speed.
    func restart() {
        guard state != .idle else { return }
        current = nil
        synth.stopSpeaking(at: .immediate)
        state = .speaking
        pickVoice(); speak()
    }
    func stop() {
        guard state != .idle else { return }
        state = .idle; current = nil; ahead = [:]
        synth.stopSpeaking(at: .immediate)
        reader.engine.speak(nil, unit: unit)
        remote(false)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    /// Lock screen and headphone buttons.
    private func remote(_ on: Bool) {
        let c = MPRemoteCommandCenter.shared()
        let commands = [c.playCommand, c.pauseCommand, c.togglePlayPauseCommand, c.nextTrackCommand, c.previousTrackCommand]
        commands.forEach { $0.removeTarget(nil) }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = on ? [MPMediaItemPropertyTitle: reader.info.title, MPMediaItemPropertyArtist: reader.info.author] : nil
        guard on else { return }
        for x in commands.prefix(3) { x.addTarget { [weak self] _ in Task { @MainActor in self?.toggle() }; return .success } }
        c.nextTrackCommand.addTarget { [weak self] _ in Task { @MainActor in self?.skip(1) }; return .success }
        c.previousTrackCommand.addTarget { [weak self] _ in Task { @MainActor in self?.skip(-1) }; return .success }
    }
}
