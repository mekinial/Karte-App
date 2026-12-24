import CoreLocation
import UIKit
import XCTest

/// Walks through the main iPhone screens with the practice meets and saves a screenshot of each.
/// GitHub's Mac build runs it and uploads the pictures, so the app can be checked without a Mac.
final class ScreenshotTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = true // keep taking pictures even if one step goes wrong
        app = XCUIApplication()
        app.launchEnvironment["KARTE_PRACTICE_ONLY"] = "1"
        // Answers "Allow" to location or notification prompts if they appear.
        addUIInterruptionMonitor(withDescription: "Permission prompts") { alert in
            for label in ["Allow While Using App", "Allow Once", "Allow"] where alert.buttons[label].exists {
                alert.buttons[label].tap()
                return true
            }
            return false
        }
    }

    /// The sign-in is kept in the Keychain: its steps must work in the app as signed here.
    func testKeychainWorksInTheApp() {
        app.launchEnvironment["KARTE_KEYCHAIN_CHECK"] = "1"
        app.launch()
        let ok = app.staticTexts["Keychain OK"].waitForExistence(timeout: 10)
        snap("zz Keychain check")
        let said = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Keychain'")).firstMatch
        XCTAssertTrue(ok, "The app's Keychain check said: \(said.exists ? said.label : "nothing")")
    }

    /// Every icon Karte draws (KarteIcon in shared) is one this iOS has: a missing one would just be blank.
    func testIconsExist() {
        for symbol in ["mappin", "flag.checkered", "car.fill", "lock.fill", "fuelpump.fill", "cup.and.saucer.fill", "parkingsign", "clock.fill",
                       "light.beacon.max.fill", "exclamationmark.triangle.fill", "burst.fill", "wrench.and.screwdriver.fill", "camera.fill", "tortoise.fill"] {
            XCTAssertNotNil(UIImage(systemName: symbol), symbol)
        }
    }

    /// What a new driver sees the first time they open Karte.
    func testWelcomeScreen() {
        app.launchEnvironment["KARTE_SHOW_WELCOME"] = "1"
        app.launch()
        _ = app.staticTexts["Drive together. Nobody lost."].waitForExistence(timeout: 5)
        snap("00 Welcome")
    }

    func testMainScreens() {
        app.launch()
        sleep(8) // the still maps of the routes take a moment here (D1 shows their sketches first)
        app.terminate()
        app.launch() // the maps drawn just now were kept, so they show at once
        snap("01 Meet list")

        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(6)
        snap("02 Meet page")
        app.swipeUp()
        snap("03 Meet page, lower")

        let start = app.buttons["Start convoy"].firstMatch
        if !start.isHittable { app.swipeUp() }
        start.tap()
        sleep(3)
        app.tap() // lets the permission monitor answer a prompt, if one is showing
        snap("04 Convoy, gathering")

        let setOff = app.buttons["Set off now"].firstMatch
        if setOff.waitForExistence(timeout: 3), setOff.isHittable { // it may set off by itself first
            setOff.tap()
            sleep(8)
            snap("05 Convoy, driving")

            // In-app turn-by-turn (Ferrostar), from the simulator's location at Marina Bay.
            let navigate = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Navigate to'")).firstMatch
            if navigate.waitForExistence(timeout: 3) {
                navigate.tap()
                sleep(2)
                app.tap() // lets the permission monitor answer a prompt, if one is showing
                sleep(12)
                snap("06 Directions")
            }
            app.swipeUp()
            snap("07 Convoy, buttons")

            // Reporting police or a hazard: the four choices.
            let report = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Report police'")).firstMatch
            if report.waitForExistence(timeout: 3) {
                report.tap()
                sleep(1)
                snap("07b Report choices")
            }

            // The end of the drive: the trip summary.
            // End (organiser), Leave (anyone else) or End practice asks first; answer it.
            let end = app.buttons.matching(NSPredicate(format: "label == 'End convoy' OR label == 'Leave convoy' OR label == 'End practice'")).firstMatch
            if end.waitForExistence(timeout: 3) {
                end.tap()
                sleep(1)
                snap("07c End convoy question")
                let confirm = app.alerts.buttons.matching(NSPredicate(format: "label == 'End for everyone' OR label == 'Leave' OR label == 'End practice'")).firstMatch
                if confirm.waitForExistence(timeout: 3), confirm.isHittable { confirm.tap() }
                sleep(2)
                snap("08 End of drive")
            }
        }

        app.navigationBars.buttons.firstMatch.tap() // back to the meet page
        sleep(1)
        app.navigationBars.buttons.firstMatch.tap() // back to the list
        sleep(1)
        let newMeet = app.buttons["New meet"].firstMatch
        if newMeet.waitForExistence(timeout: 3) {
            newMeet.tap()
            sleep(1)
            snap("08 New meet")
            // Pick a start and a finish so the route map shows, then bend it with one tap.
            if pick("Meet at", "Marina Bay car park"), pick("Finish", "Changi Village") {
                sleep(5)
                // Scroll the form (dragging near the top, off the map) to bring the whole map into view.
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.32))
                    .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)))
                sleep(1)
                let map = app.descendants(matching: .any).matching(identifier: "route-shaper-map").firstMatch
                if map.waitForExistence(timeout: 5) {
                    snap("09 New meet, route")
                    map.coordinate(withNormalizedOffset: CGVector(dx: 0.35, dy: 0.25)).tap()
                    sleep(5)
                    snap("09b New meet, scenic route")
                }
            }
        }
    }

    /// The road-warning drill on a practice drive (ConvoySimulator), with you driving in the convoy:
    /// the leader stops suddenly (red note), then later slows right down ahead (slowdown note).
    func testRoadWarnings() {
        joinPracticeDrive()
        let stop = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'stopped suddenly'")).firstMatch
        if stop.waitForExistence(timeout: 120) {
            sleep(1)
            snap("05d Sudden stop ahead")
        }
        let slow = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'is down to'")).firstMatch
        if slow.waitForExistence(timeout: 120) {
            sleep(1)
            snap("05e Slowdown ahead")
        }
    }

    /// The CarPlay map at a car screen's shape (CarScreenPreview), during the same drill.
    /// CarPlay's own buttons and alerts are drawn by the car, so they aren't in these pictures.
    func testCarPlayMap() {
        app.launchEnvironment["KARTE_CARPLAY_PREVIEW"] = "1"
        addTeardownBlock { XCUIDevice.shared.orientation = .portrait }
        joinPracticeDrive()
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(12) // everyone checks in (about 12 s) and the convoy sets off
        snap("C1 CarPlay map, driving")
        // The red note isn't on this screen, so the drill is waited for by time: the leader stops
        // about 27 s after setting off and stays stopped for 15 s.
        sleep(28)
        snap("C2 CarPlay map, leader stopped")
        sleep(30)
        snap("C3 CarPlay map, later")
        XCUIDevice.shared.orientation = .portrait
    }

    /// The real CarPlay screen, on the simulator's car display (.github/scripts/carplay-pictures.sh connects
    /// it first). CarPlay's home screen and its bars belong to apps of Apple's own, looked for by name here.
    func testCarPlayScreen() {
        joinPracticeDrive()
        for id in ["com.apple.CarPlayApp", "com.apple.CarPlay", "com.apple.CarPlayTemplateUIHost"] {
            let car = XCUIApplication(bundleIdentifier: id)
            print("CARPLAY \(id) state \(car.state.rawValue)")
            guard car.state != .notRunning, car.state != .unknown else { continue }
            let icon = car.icons["Karte"].firstMatch
            print("CARPLAY \(id) Karte icon \(icon.exists)")
            if icon.exists { icon.tap(); sleep(5) }
        }
        let bars = XCUIApplication(bundleIdentifier: "com.apple.CarPlayTemplateUIHost")
        func snapCar(_ name: String) {
            guard XCUIScreen.screens.count > 1, let screen = XCUIScreen.screens.last else { return }
            let shot = XCTAttachment(screenshot: screen.screenshot())
            shot.name = name
            shot.lifetime = .keepAlways
            add(shot)
            print("CARPLAY \(name): \(bars.buttons.allElementsBoundByIndex.map(\.label))")
        }
        snapCar("P1 CarPlay, gathering")
        sleep(10)
        snapCar("P2 CarPlay, driving")
        sleep(12)
        snapCar("P3 CarPlay, driving on")

        let report = bars.buttons["CPSMapButton1"].firstMatch
        if report.exists {
            report.tap()
            sleep(2)
            snapCar("P4 CarPlay, report")
            let police = bars.buttons["Police"].firstMatch
            if police.exists { police.tap() }
            sleep(2)
            snapCar("P5 CarPlay, reported")
        }
        // Directions started on the phone show in the car too (in practice the car has no button for them).
        let navigate = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Navigate to'")).firstMatch
        if navigate.waitForExistence(timeout: 3) {
            navigate.tap()
            sleep(15)
            snapCar("P6 CarPlay, directions")
        }
        let whole = bars.buttons["CPSMapButton4"].firstMatch
        if whole.exists {
            whole.tap()
            sleep(5)
            snapCar("P7 CarPlay, whole convoy")
        }
    }

    /// The widget and the lock screen's look at a drive, in light and dark (LockScreenPreview).
    func testLockScreenPieces() {
        app.launchEnvironment["KARTE_WIDGET_PREVIEW"] = "1"
        app.launch()
        sleep(1)
        snap("W1 Lock screen pieces")
        app.terminate()
        app.launchEnvironment["KARTE_DARK"] = "1"
        app.launch()
        sleep(1)
        snap("W2 Lock screen pieces, dark")
    }

    /// The convoy on the real lock screen and in the Dynamic Island.
    func testConvoyOnLockScreen() {
        joinPracticeDrive()
        sleep(14) // everyone checks in and the convoy sets off
        XCUIDevice.shared.press(.home)
        sleep(3)
        snap("W3 Dynamic Island")
        // Apple gives tests no lock button; this one is in XCUIDevice but not in its public list.
        let lock = NSSelectorFromString("pressLockButton")
        guard XCUIDevice.shared.responds(to: lock) else { return }
        XCUIDevice.shared.perform(lock)
        sleep(2)
        XCUIDevice.shared.perform(lock) // wakes it, still locked
        sleep(3)
        snap("W4 Lock screen")
        XCUIDevice.shared.press(.home) // open again for the next test
        sleep(1)
    }

    /// Driving for a while with nothing tapped, while the iPhone build films the screen (iphone.yml),
    /// to check the cars and the camera move smoothly. Skipped in the main screenshot run.
    func testDrivingVideo() {
        joinPracticeDrive()
        sleep(50)
    }

    /// Says Going to the practice meet and starts its convoy, with the simulator's location well
    /// away from the route so your car drives with the others instead of sitting where the GPS is.
    private func joinPracticeDrive() {
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: 1.2834, longitude: 103.70))
        addTeardownBlock { XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: 1.2834, longitude: 103.8607)) }
        app.launch()
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        let going = app.buttons["Going"].firstMatch
        if going.waitForExistence(timeout: 3) {
            if !going.isHittable { app.swipeUp() }
            going.tap()
            sleep(1)
        }
        let start = app.buttons["Start convoy"].firstMatch
        if !start.isHittable { app.swipeUp() }
        start.tap()
        sleep(3)
        app.tap() // lets the permission monitor answer a prompt, if one is showing
    }

    /// Opens the picker whose label contains [label] and chooses [place]; false if it isn't there.
    private func pick(_ label: String, _ place: String) -> Bool {
        let picker = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
        guard picker.waitForExistence(timeout: 3) else { return false }
        picker.tap()
        let choice = app.buttons[place].firstMatch
        guard choice.waitForExistence(timeout: 3) else { return false }
        choice.tap()
        sleep(1)
        return true
    }

    /// "Save map for offline": saves the shortest practice route's map, and shows it's still used after a restart.
    func testSavedMap() {
        app.launch()
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        app.swipeUp()
        let save = app.buttons["Save map for offline"].firstMatch
        XCTAssertTrue(save.waitForExistence(timeout: 5), "No save button")
        snap("O1 Offline map, before")
        save.tap()
        let done = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Map saved on this phone'")).firstMatch
        let saved = done.waitForExistence(timeout: 90)
        snap("O2 Offline map, saved")
        XCTAssertTrue(saved, "The map wasn't saved in time")
        app.terminate()
        app.launch()
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        app.swipeUp()
        XCTAssertTrue(done.waitForExistence(timeout: 10), "The saved map was forgotten")
        let start = app.buttons["Start convoy"].firstMatch
        if start.waitForExistence(timeout: 3) {
            start.tap()
            sleep(8)
            snap("O3 Convoy on the saved map")
            app.navigationBars.buttons.firstMatch.tap() // back to the meet page
            sleep(1)
        }
        let remove = app.buttons["Remove"].firstMatch
        if remove.waitForExistence(timeout: 3) { remove.tap() }
        XCTAssertTrue(save.waitForExistence(timeout: 5), "The saved map can't be removed")
    }

    /// The same main screens in dark mode, to check contrast at night.
    func testDarkScreens() {
        app.launchEnvironment["KARTE_DARK"] = "1"
        app.launch()
        snap("D1 Meet list, dark")
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        snap("D2 Meet page, dark")
        app.swipeUp()
        snap("D3 Meet page lower, dark")
        let start = app.buttons["Start convoy"].firstMatch
        if start.waitForExistence(timeout: 3) {
            start.tap()
            sleep(3)
            app.tap() // lets the permission monitor answer a prompt, if one is showing
            snap("D4 Convoy, dark")
            app.navigationBars.buttons.firstMatch.tap() // back to the meet page
            sleep(1)
        }
        app.navigationBars.buttons.firstMatch.tap() // back to the list
        sleep(1)
        let newMeet = app.buttons["New meet"].firstMatch
        if newMeet.waitForExistence(timeout: 3) {
            newMeet.tap()
            sleep(1)
            snap("D5 New meet, dark")
        }
    }

    /// The main screens with the phone sideways, as in many car mounts.
    func testLandscapeScreens() {
        // Upright again afterwards even if this test fails, so the next test's screenshots aren't sideways.
        addTeardownBlock { XCUIDevice.shared.orientation = .portrait }
        app.launch()
        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(2)
        snap("L1 Meet list, sideways")
        app.staticTexts["Sunrise run to Woodlands"].firstMatch.tap()
        sleep(1)
        snap("L2 Meet page, sideways")
        // Start the convoy upright, as the portrait test does (tapping it sideways didn't open the
        // convoy on the test phone), then turn sideways again, like clipping the phone into a mount.
        XCUIDevice.shared.orientation = .portrait
        sleep(1)
        let start = app.buttons["Start convoy"].firstMatch
        if start.waitForExistence(timeout: 3) {
            start.tap()
            sleep(3)
            app.tap() // lets the permission monitor answer a prompt, if one is showing
            XCUIDevice.shared.orientation = .landscapeLeft
            sleep(2)
            snap("L3 Convoy gathering, sideways")
            // The practice convoy may set off by itself (the last car arrives) just before the tap:
            // either way it ends up driving.
            let setOff = app.buttons["Set off now"].firstMatch
            if setOff.waitForExistence(timeout: 3), setOff.isHittable {
                setOff.tap()
            }
            sleep(3)
            snap("L4 Convoy driving, sideways")
        }
        XCUIDevice.shared.orientation = .portrait
    }

    private func snap(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
