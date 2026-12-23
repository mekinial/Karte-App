import CarPlay
import MapKit
import Shared
import UIKit

/// Karte's directions as CarPlay's own turn card and arrival bar, on the car's screen (and behind the
/// wheel, in cars that show turns there). The card takes the convoy's colour: green together, red split.
@MainActor
final class CarPlayDirections {
    private let template: CPMapTemplate
    private var session: CPNavigationSession?
    private var trip: CPTrip?
    private var turn: CPManeuver?
    /// What the card says, without its distances: a new card only when this changes.
    private var turnKey = ""
    private var shownDistances = ""

    init(template: CPMapTemplate) {
        self.template = template
    }

    func show(_ guidance: TurnByTurn.Guidance, state: ConvoyState) {
        guard guidance.navigating, !state.isEnded else {
            cancel()
            return
        }
        if guidance.arrived {
            session?.finishTrip()
            forget()
            return
        }
        if session == nil { start(state) }
        guard let session, let trip else { return }

        let toTurn = CPTravelEstimates(
            distanceRemaining: Self.length(guidance.metersToTurn),
            // To the next turn, at the drive's average pace: the directions don't time each turn.
            timeRemaining: guidance.metersLeft > 0 ? guidance.secondsLeft * min(1, guidance.metersToTurn / guidance.metersLeft) : 0
        )
        let words = guidance.hasTurn ? guidance.instruction : "Finding the way…"
        let key = "\(guidance.turn.name) \(words)"
        if key != turnKey {
            turnKey = key
            let next = CPManeuver()
            next.instructionVariants = [words]
            next.symbolImage = CarPlayPictures.turn(guidance.hasTurn ? guidance.turn : .offRoute)
            next.initialTravelEstimates = toTurn
            turn = next
            session.upcomingManeuvers = [next]
            shownDistances = ""
        }
        // The words change every 10 to 100 metres; the car needn't hear about every metre between.
        let distances = "\(guidance.distanceToTurn) \(guidance.remaining)"
        if guidance.hasTurn, distances != shownDistances, let turn {
            shownDistances = distances
            session.updateEstimates(toTurn, for: turn)
            template.updateEstimates(
                CPTravelEstimates(distanceRemaining: Self.length(guidance.metersLeft), timeRemaining: guidance.secondsLeft),
                for: trip
            )
        }
    }

    /// Directions were closed, or the car went away.
    func cancel() {
        session?.cancelTrip()
        forget()
    }

    private func start(_ state: ConvoyState) {
        let here = TurnByTurn.shared.guidance.me ?? MapInk.coordinate(state.route.start)
        let trip = CPTrip(origin: Self.place(here), destination: Self.place(MapInk.coordinate(state.nextTarget)), routeChoices: [])
        trip.destination.name = state.nextTargetName
        self.trip = trip
        session = template.startNavigationSession(for: trip)
    }

    private func forget() {
        session = nil
        trip = nil
        turn = nil
        turnKey = ""
        shownDistances = ""
    }

    private static func place(_ at: CLLocationCoordinate2D) -> MKMapItem {
        MKMapItem(placemark: MKPlacemark(coordinate: at))
    }

    /// Rounded as on the phone (TurnByTurnText.distance), so the car doesn't show "347 m".
    private static func length(_ meters: Double) -> Measurement<UnitLength> {
        let m = max(0, meters)
        if m < 100 { return Measurement(value: (m / 10).rounded() * 10, unit: .meters) }
        if m < 975 { return Measurement(value: (m / 50).rounded() * 50, unit: .meters) }
        return Measurement(value: (m / 100).rounded() / 10, unit: .kilometers)
    }
}
