import ListenupContract
import Shared

/// What a reader who may make reading orders finds on the series page. Without the permission it is absent; only a
/// server that couldn't fill an order leaves it there, grayed.
struct SeriesOrderMaking: Hashable {
    /// "New Reading Order…" is in the menu.
    var isOffered = false
    /// Whether the connected server takes books into an order, without which one is of no use.
    var availability = OptionAvailability.available
    /// The sheet that asks for a new order's name, while it is open.
    var form: NewOrderForm?
    /// Books that came to the series after the reader last changed the order showing.
    var newBooks: NewBooksNote?
}

struct NewOrderForm: Hashable {
    /// Why the name given was refused.
    var nameError: String?
    var isCreating = false
}

/// "2 new books in Cosmere aren't in this order", with the way to the editor.
struct NewBooksNote: Hashable {
    let orderId: String
    let text: String
    /// "Add Them"
    let action: String
}

extension SeriesOrderMaking {
    init(_ ready: SeriesDetailUiStateReady) {
        self.init(
            isOffered: ready.canMakeOrders,
            availability: OptionAvailability(ready.makingOrders),
            form: ready.newOrder.map { NewOrderForm(nameError: $0.nameError?.message, isCreating: $0.isCreating) },
            newBooks: ready.nudge.map { nudge in
                let count = Int(nudge.count)
                return NewBooksNote(
                    orderId: nudge.orderId,
                    text: ReadingOrderEditorText.newBooks(count, in: nudge.seriesName),
                    action: ReadingOrderEditorText.addNewBooks(count)
                )
            }
        )
    }
}

/// The order just made, whose editor opens once the sheet that named it has left the screen: the window shows one
/// sheet at a time (HIG, Sheets), and either piece of news may come first.
struct MadeOrderHandover: Equatable {
    var isNameSheetUp = false
    var madeOrderId: String?

    var orderToEdit: String? { isNameSheetUp ? nil : madeOrderId }
}
