import AVFoundation
import Shared

/// The phone's voice: one for directions and driving warnings, so they take turns instead of talking
/// over each other. Music or a podcast dips while it speaks and comes back up after.
final class PhoneVoice: NSObject, AVSpeechSynthesizerDelegate {
    static let shared = PhoneVoice()
    let synth = AVSpeechSynthesizer()

    private override init() {
        super.init()
        synth.delegate = self
    }

    /// Spoken audio that dips music instead of stopping it, also with the screen locked.
    func prepare() {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .voicePrompt, options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) { release() }
    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) { release() }

    /// Gives the sound back once nothing more is waiting to be said.
    private func release() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { [synth] in
            guard !synth.isSpeaking else { return }
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}

/// Says the driving warnings aloud ("Careful. Aisha stopped suddenly, 800 metres ahead"), so nobody has
/// to look at the phone: also with the screen locked, or with Waze or Google Maps in front, while the
/// convoy keeps the app running (MyLocation). The words, and what counts as new, come from the shared
/// code, the same as on Android. Quiet when you're only watching, or when it's switched off.
final class WarningVoice {
    static let shared = WarningVoice()

    private let announcer = NoteAnnouncer()
    private var watcher: Watcher?

    private init() {}

    /// Listens to the convoy from now on.
    func start() {
        guard watcher == nil else { return }
        watcher = ConvoySession.shared.watch { [weak self] state in
            DispatchQueue.main.async { self?.onState(state) }
        }
    }

    /// The switch in the driving panel.
    func setOn(_ on: Bool) {
        SpokenWarnings.shared.set(on: on)
        if !on { PhoneVoice.shared.synth.stopSpeaking(at: .immediate) }
    }

    private func onState(_ state: ConvoyState) {
        guard ConvoySession.shared.wasStarted() else { return }
        // Always asked, so what came up while it was off isn't all read out when it's switched on.
        let fresh = announcer.fresh(state: state, now: Int64(ProcessInfo.processInfo.systemUptime * 1000))
        guard !fresh.isEmpty, state.myCarId != nil, SpokenWarnings.shared.isOn() else { return }
        let texts = fresh.compactMap(\.spoken).prefix(2)
        guard !texts.isEmpty else { return }
        let voice = PhoneVoice.shared
        voice.prepare()
        // A sudden stop doesn't wait for a direction to finish.
        if fresh.contains(where: { $0.urgent }) { voice.synth.stopSpeaking(at: .immediate) }
        for text in texts {
            let utterance = AVSpeechUtterance(string: text)
            utterance.voice = AVSpeechSynthesisVoice(language: "en-GB")
            voice.synth.speak(utterance)
        }
    }
}
