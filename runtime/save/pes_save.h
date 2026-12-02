#pragma once
// PES 2017 save files: the container the game writes, and the EDIT00000000
// player/team data inside it.
//
// What is implemented here is only what has been checked against a real save:
//
//  * The container. PES 2016-2021 saves are a 320-byte encryption header, a
//    176-byte file header (PES 2017), then description, logo, data.dat and a
//    UTF-16 serial, each block XORed with an MT19937 stream keyed from the
//    save's header. The PES 2017 master key and the layout were verified on a
//    real EDIT00000000 (block sizes add up to the file length exactly, the file
//    header says "EDIT", and re-encrypting reproduces the file).
//
//  * EDIT00000000. 120-byte header, 21,000 player records of 188 bytes (a
//    116-byte player entry followed by its 72-byte appearance entry), then the
//    team table at 0x3C3E58 with 480-byte records. Player name, shirt name and
//    the attribute bit fields, and team id/manager/name/short name, are read
//    with the bit ordering 4ccEditor uses and were checked against real
//    records ("R. OVELAR", "FC BARCELONA", attack 81, age 33).
//
//  * Everything else. A save that decrypts but is not an EDIT file (Master
//    League, Become a Legend) is exposed as its decrypted bytes for search and
//    offset patching, with its real container metadata. No Master League or BAL
//    data layout is claimed: none has been verified against a PES 2017 career
//    save, and inventing offsets would corrupt careers.
//
// A save that is not encrypted at all is accepted as raw data when it looks
// like an EDIT file (the console builds may write the same data without the PC
// container); its bytes are written back unchanged in shape.
//
//  * The Android port's saves. The port is the Xbox 360 title and provides no
//    content container, so the title's own save is what sits in data.bin: an
//    80-byte header (type in the first byte, 0x50 as a big-endian word at 4,
//    the data size at 8) followed by plain data. Checked against a real Master
//    League, Become a Legend and SYSTEM save exported from the port; they are
//    opened as ML, BAL and System saves, and are value-searchable and
//    offset-patchable like a decrypted career save. Nothing in them is
//    encrypted, so Commit() writes the header back untouched.
//
// No checksum is stored in the container: the size fields in the file header
// are the integrity check, and Commit() reopens what it wrote before replacing
// the original. Callers keep a copy of the original first.
//
// Format references, used for the layouts and not copied as code:
//   pesXdecrypter (public domain) and pes21-ml-editor (Apache-2.0) for the
//   container cipher; 4ccEditor (zlib) and the PES 2017 Edit file wiki page
//   for EDIT field offsets and bit order.
#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace save
{
    enum class Kind { Unknown, Edit, MasterLeague, Legend, System, Other };
    const char* KindName(Kind kind);

    /** One editable player field: where it lives and what it means. */
    struct Field
    {
        const char* key;
        const char* label;
        uint16_t byte;
        uint8_t bit;
        uint8_t bits;
        int minimum;   // PES's own limit, for the app's sliders
        int maximum;
    };
    const Field* Fields(size_t& count);

    /**
     * A career squad word is a whole player ID, and PES 2017 gives players that
     * are not in the base range their own ID blocks instead of renumbering the
     * database: 262,144 (0x40000) for generic players, where a copy of a real
     * player is stored as 262,144 plus that player's ID (the community's PES 2017
     * "fake players" list; only some IDs are named there), 1,048,576 (0x100000)
     * for created players, and 1,073,741,824 (0x40000000) for the AFC Champions
     * League squads. The block is part of the ID, not a flag beside a smaller
     * one, so the screen shows the ID whole and names its block.
     */
    enum class CareerPlayerSet
    {
        Base,      // under 262,144
        Generic,   // 262,144 and up: generic-name copy of a real player
        Created,   // 1,048,576 and up: created players
        Acl,       // 1,073,741,824 and up: AFC Champions League
    };

    struct CareerPlayer
    {
        uint32_t id = 0;   // the player ID as the save stores it
        CareerPlayerSet set = CareerPlayerSet::Base;
    };

    /** One club in a career save's team table (the Android port's layout). */
    struct CareerTeam
    {
        uint16_t id = 0;               // the PES team id (low 16 bits of the first word)
        std::string name;              // PES display name, e.g. "ARSENAL FC"
        std::string shortName;         // three letters, e.g. "ARS"
        std::vector<CareerPlayer> squad;
    };

    struct Summary
    {
        bool open = false;
        Kind kind = Kind::Unknown;
        bool encrypted = false;
        std::string error;
        std::string fileType;       // "EDIT", "ML", ...
        std::string description;    // the save's own description block
        std::string serial;
        uint32_t fileSize = 0;
        uint32_t dataSize = 0;
        int players = 0;
        int teams = 0;
    };

    class File
    {
    public:
        bool Open(const std::string& path, std::string& error);
        bool OpenBytes(std::vector<uint8_t> bytes, std::string& error);
        bool Commit(const std::string& path, std::string& error) const;

        const Summary& Info() const { return summary; }
        bool Valid() const { return summary.open; }
        Kind GetKind() const { return summary.kind; }
        const std::vector<uint8_t>& Data() const { return data; }
        const std::vector<uint8_t>& Bytes() const { return encryptedBytes; }

        // ---- EDIT00000000 ------------------------------------------------
        bool EditReady() const;
        int PlayerCount() const;
        int TeamCount() const;
        bool ReadPlayer(int index, uint32_t& id, std::string& name, std::string& shirtName,
                        std::vector<int>& values) const;
        bool WriteField(int index, const std::string& key, int value, std::string& error);
        bool WriteText(int index, const std::string& key, const std::string& value, std::string& error);
        bool ReadTeam(int index, uint32_t& id, uint32_t& manager, std::string& name,
                      std::string& shortName) const;
        bool WriteTeam(int index, const std::string& key, const std::string& value, std::string& error);

        // ---- the port's career team table --------------------------------
        /** True when this is a port ML/BAL save with the 600-slot team table. */
        bool CareerReady() const;
        /** Team slots in the table (600), or 0 when there is no table. */
        int CareerTeamCount() const;
        /** One club; false for an empty slot or one past the table. */
        bool ReadCareerTeam(int slot, CareerTeam& team) const;

        // ---- any decrypted save ------------------------------------------
        /** Every offset holding `value`, little-endian, and big-endian in a port save. */
        std::vector<uint32_t> FindValue(uint32_t value, size_t limit) const;
        bool Patch(uint32_t offset, const std::vector<uint8_t>& bytes, std::string& error);

    private:
        bool Parse(std::string& error);
        bool Decrypt(std::string& error);
        bool LooksLikeEdit() const;
        std::vector<uint8_t> Encrypt(std::string& error) const;
        bool InBounds(size_t offset, size_t length) const { return offset <= data.size() && length <= data.size() - offset; }
        int ReadBits(size_t byte, int startBit, int bits) const;
        void WriteBits(size_t byte, int startBit, int bits, int value);
        void RefreshSummary();

        Summary summary;
        bool encrypted = false;
        bool portSave = false;           // the port's own header + plain data
        uint8_t portType = 0;            // the title's slot type byte
        std::vector<uint8_t> portHeader; // 80 bytes, as read
        std::vector<uint8_t> encryptionHeader;   // 320 bytes, plain
        std::vector<uint8_t> fileHeader;         // 176 bytes, plain
        std::vector<uint8_t> description;
        std::vector<uint8_t> logo;
        std::vector<uint8_t> data;               // data.dat, or the whole raw file
        std::vector<uint8_t> serial;
        std::vector<uint8_t> encryptedBytes;     // the file as opened
    };

    // ---- container math, exposed for tests ------------------------------
    constexpr size_t kEncryptionHeader = 320;
    constexpr size_t kFileHeader = 176;
    constexpr size_t kMaxSave = 256u * 1024u * 1024u;

    /** PES 2017's 64-byte master key (published by pesXdecrypter). */
    const uint8_t* MasterKey();
    /** XOR `buffer` with the MT19937 stream `key` seeds. Symmetric. */
    void Crypt(const uint8_t key[64], uint8_t* buffer, size_t length);
    /** The header the Android port's saves start with (the title's own). */
    constexpr size_t kPortHeader = 0x50;

    // The career team table sits at the start of a port ML/BAL save's data:
    // 600 slots of 1,312 bytes, the club's id in the low 16 bits of the first
    // word, its name at +4, short name at +0x4A, and 32 squad entries of eight
    // bytes at +0xF8. Measured on real Master League and BAL saves.
    constexpr size_t kCareerTeamSlots = 600;
    constexpr size_t kCareerTeamSize = 1312;
    constexpr size_t kCareerTeamName = 4;
    constexpr size_t kCareerTeamShort = 0x4A;
    constexpr size_t kCareerSquad = 0xF8;
    constexpr size_t kCareerSquadSlots = 32;
    constexpr size_t kCareerSquadEntry = 8;
    constexpr uint32_t kCareerPlayerGeneric = 0x40000;   // 262,144: generic-name copy of a real player
    constexpr uint32_t kCareerPlayerCreated = 0x100000;  // 1,048,576: created players
    constexpr uint32_t kCareerPlayerAcl = 0x40000000;    // 1,073,741,824: AFC Champions League

    /** Which block a stored player ID belongs to. */
    inline CareerPlayerSet ClassifyCareerPlayer(uint32_t id)
    {
        if (id >= kCareerPlayerAcl) return CareerPlayerSet::Acl;
        if (id >= kCareerPlayerCreated) return CareerPlayerSet::Created;
        if (id >= kCareerPlayerGeneric) return CareerPlayerSet::Generic;
        return CareerPlayerSet::Base;
    }

    /**
     * The real name the community's PES 2017 fake-players list gives for a
     * generic (262,144+) player ID, or nullptr when the list has no row for it.
     * The table is the list's ID column only: ID = 262,144 + real ID, so the
     * stored word is the lookup key. The list is community-maintained and not
     * exhaustive; a caller shows the ID alone when this returns nullptr.
     */
    const char* FakePlayerName(uint32_t id);

    /**
     * How many rows of that table break the list's rule ID = 262,144 + REAL ID,
     * or are out of order. Zero is the only good answer: a mistyped ID would
     * otherwise return another player's name. Exposed for the save test.
     */
    int FakePlayerTableErrors();

    /** The block sizes a decrypted PES 2017 file header declares. */
    bool HeaderSizes(const uint8_t header[kFileHeader], uint32_t& dataSize, uint32_t& logoSize,
                     uint32_t& descriptionSize, uint32_t& serialChars);
}
