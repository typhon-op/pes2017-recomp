#include "save/pes_save.h"

#include <algorithm>
#include <cstdio>
#include <cstring>

namespace save
{
namespace
{
    // ---- MT19937, as pesXdecrypter seeds it --------------------------------
    struct Mt
    {
        uint32_t mt[624]{};
        int index = 624;

        void Seed(const uint32_t key[16])
        {
            mt[0] = 19650218u;
            for (uint32_t i = 1; i < 624; i++)
                mt[i] = 1812433253u * (mt[i - 1] ^ (mt[i - 1] >> 30)) + i;

            uint32_t i = 1, j = 0;
            for (uint32_t k = 624; k > 0; k--)
            {
                mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >> 30)) * 1664525u)) + key[j] + j;
                i++; j++;
                if (i >= 624) { mt[0] = mt[623]; i = 1; }
                if (j >= 16) j = 0;
            }
            for (uint32_t k = 623; k > 0; k--)
            {
                mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >> 30)) * 1566083941u)) - i;
                i++;
                if (i >= 624) { mt[0] = mt[623]; i = 1; }
            }
            mt[0] = 0x80000000u;
            index = 624;
        }

        uint32_t Next()
        {
            if (index >= 624)
            {
                for (int k = 0; k < 624; k++)
                {
                    const uint32_t y = (mt[k] & 0x80000000u) | (mt[(k + 1) % 624] & 0x7fffffffu);
                    mt[k] = mt[(k + 397) % 624] ^ (y >> 1) ^ ((y & 1u) ? 0x9908b0dfu : 0u);
                }
                index = 0;
            }
            uint32_t y = mt[index++];
            y ^= y >> 11;
            y ^= (y << 7) & 0x9d2c5680u;
            y ^= (y << 15) & 0xefc60000u;
            y ^= y >> 18;
            return y;
        }
    };

    uint32_t Rol(uint32_t x, int n) { return (x << n) | (x >> (32 - n)); }
    uint32_t Ror(uint32_t x, int n) { return (x >> n) | (x << (32 - n)); }

    uint32_t Read32(const uint8_t* p)
    {
        return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
    }
    uint16_t Read16(const uint8_t* p) { return uint16_t(p[0] | (p[1] << 8)); }
    void Put32(uint8_t* p, uint32_t v)
    {
        p[0] = uint8_t(v); p[1] = uint8_t(v >> 8); p[2] = uint8_t(v >> 16); p[3] = uint8_t(v >> 24);
    }

    uint8_t Shuffled(const uint8_t* master, int i)
    {
        // Byte order reversed inside each 8-byte group.
        return master[(i / 8) * 8 + (7 - i % 8)];
    }

    std::vector<uint8_t> ShuffleKey(const uint8_t* master)
    {
        std::vector<uint8_t> out(64);
        for (int i = 0; i < 64; i++) out[i] = Shuffled(master, i);
        return out;
    }

    std::string CString(const uint8_t* p, size_t n)
    {
        size_t len = 0;
        while (len < n && p[len]) len++;
        return std::string(reinterpret_cast<const char*>(p), len);
    }

    // PES 2017 EDIT00000000 layout, verified on a real file.
    constexpr size_t kEditHeader = 120;
    constexpr size_t kPlayerCount = 21000;
    constexpr size_t kPlayerSize = 188;
    constexpr size_t kPlayerName = 0x34;
    constexpr size_t kPlayerShirt = 0x62;
    constexpr size_t kTeamStart = 120 + 21000 * 188;   // 0x3C3E58
    constexpr size_t kTeamSize = 480;
    constexpr size_t kTeamName = 0x98;
    constexpr size_t kTeamShort = 0xDE;

    const Field kFields[] = {
        // key            label                 byte  bit bits min max
        { "attack",         "Attacking Prowess", 0x10, 0, 7, 40, 99 },
        { "defence",        "Defensive Prowess", 0x10, 7, 7, 40, 99 },
        { "goalkeeping",    "Goalkeeping",       0x11, 6, 7, 40, 99 },
        { "dribbling",      "Dribbling",         0x12, 5, 7, 40, 99 },
        { "finishing",      "Finishing",         0x14, 0, 7, 40, 99 },
        { "lowPass",        "Low Pass",          0x14, 7, 7, 40, 99 },
        { "loftedPass",     "Lofted Pass",       0x15, 6, 7, 40, 99 },
        { "header",         "Header",            0x16, 5, 7, 40, 99 },
        { "form",           "Form",              0x17, 4, 3, 0, 7 },
        { "swerve",         "Swerve",            0x18, 0, 7, 40, 99 },
        { "catching",       "Catching",          0x18, 7, 7, 40, 99 },
        { "clearing",       "Clearing",          0x19, 6, 7, 40, 99 },
        { "reflexes",       "Reflexes",          0x1A, 5, 7, 40, 99 },
        { "injury",         "Injury Resistance", 0x1B, 4, 2, 0, 2 },
        { "bodyControl",    "Body Control",      0x1C, 0, 7, 40, 99 },
        { "physicalContact","Physical Contact",  0x1C, 7, 7, 40, 99 },
        { "kickingPower",   "Kicking Power",     0x1D, 6, 7, 40, 99 },
        { "explosivePower", "Explosive Power",   0x1E, 5, 7, 40, 99 },
        { "age",            "Age",               0x20, 0, 6, 15, 50 },
        { "position",       "Registered Position",0x20, 6, 4, 0, 12 },
        { "playStyle",      "Playing Style",     0x21, 3, 5, 0, 31 },
        { "nation",         "Nationality",       0x0A, 0, 16, 0, 65535 },
        { "height",         "Height (cm)",       0x0C, 0, 8, 155, 210 },
        { "weight",         "Weight (kg)",       0x0D, 0, 8, 30, 127 },
    };
}

const char* KindName(Kind kind)
{
    switch (kind)
    {
    case Kind::Edit:         return "EDIT00000000";
    case Kind::MasterLeague: return "Master League";
    case Kind::Legend:       return "Become a Legend";
    case Kind::System:       return "System data";
    case Kind::Other:        return "Save";
    case Kind::Unknown:
    default:                 return "Unknown";
    }
}

const Field* Fields(size_t& count) { count = sizeof(kFields) / sizeof(kFields[0]); return kFields; }

const uint8_t* MasterKey()
{
    static const uint8_t key[64] = {
        0x9B, 0xC7, 0x13, 0x28, 0x2D, 0xE8, 0x47, 0x75, 0x4D, 0x52, 0x9E, 0x35, 0x90, 0xAA, 0x6A, 0x7A,
        0x5C, 0xFA, 0x60, 0x9F, 0x6A, 0x32, 0x04, 0x57, 0xB8, 0x9F, 0x59, 0xA5, 0x5F, 0xAC, 0x7D, 0x62,
        0xFE, 0x10, 0x2A, 0xD6, 0x95, 0xFA, 0xDF, 0xA0, 0x68, 0xBD, 0x40, 0x95, 0x47, 0x9C, 0xBB, 0x40,
        0xF2, 0x94, 0x49, 0x3C, 0xC8, 0xE0, 0x94, 0x9D, 0x7B, 0x01, 0x6F, 0xF2, 0xC5, 0x3A, 0x2C, 0xE5,
    };
    return key;
}

void Crypt(const uint8_t key[64], uint8_t* buffer, size_t length)
{
    uint32_t words[16];
    for (int i = 0; i < 16; i++) words[i] = Read32(key + i * 4);
    Mt mt;
    mt.Seed(words);
    uint32_t c0 = mt.Next(), c1 = mt.Next(), c2 = mt.Next(), c3 = mt.Next();

    size_t pos = 0;
    for (; pos + 4 <= length; pos += 4)
    {
        const uint32_t c4 = mt.Next();
        Put32(buffer + pos, Read32(buffer + pos) ^ c4 ^ c3 ^ c2 ^ c1 ^ c0);
        c0 = Ror(c1, 15);
        c1 = Rol(c2, 11);
        c2 = Rol(c3, 7);
        c3 = Ror(c4, 13);
    }
    if (pos < length)
    {
        uint8_t tail[4]{};
        const size_t rest = length - pos;
        std::memcpy(tail, buffer + pos, rest);
        const uint32_t v = Read32(tail) ^ mt.Next() ^ c3 ^ c2 ^ c1 ^ c0;
        uint8_t out[4];
        Put32(out, v);
        std::memcpy(buffer + pos, out, rest);
    }
}

bool HeaderSizes(const uint8_t header[kFileHeader], uint32_t& dataSize, uint32_t& logoSize,
                 uint32_t& descriptionSize, uint32_t& serialChars)
{
    dataSize = Read32(header + 64);
    logoSize = Read32(header + 68);
    descriptionSize = Read32(header + 72);
    serialChars = Read32(header + 76);
    return uint64_t(dataSize) + logoSize + descriptionSize + uint64_t(serialChars) * 2 + kEncryptionHeader +
               kFileHeader <= kMaxSave;
}

namespace
{
    // The save the Android port writes. The title builds the Xbox 360 save
    // itself and the console's content container (the encryption header and
    // the serial) is a kernel service the port does not provide, so what lands
    // in data.bin is the title's own layout, unencrypted: an 80-byte header
    // with the slot type in the first byte, 0x50 as a big-endian word at 4 and
    // the data size at 8, then the data. Checked against a real Master League,
    // Become a Legend and SYSTEM save exported from the port.
    constexpr uint8_t kPortMasterLeague = 0x0A;
    constexpr uint8_t kPortLegend = 0x0B;
    constexpr uint8_t kPortSystem = 0x10;

    uint32_t ReadBe32(const uint8_t* p)
    {
        return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | uint32_t(p[3]);
    }

    uint16_t ReadBe16(const uint8_t* p)
    {
        return uint16_t((uint16_t(p[0]) << 8) | p[1]);
    }

    bool PortLayout(const std::vector<uint8_t>& in)
    {
        if (in.size() <= kPortHeader) return false;
        // A container's first bytes are ciphertext; the header length word is
        // the title's own and lands in the same place in every port save.
        return ReadBe32(in.data() + 4) == kPortHeader;
    }

    Kind PortKind(uint8_t type)
    {
        switch (type)
        {
        case kPortMasterLeague: return Kind::MasterLeague;
        case kPortLegend:       return Kind::Legend;
        case kPortSystem:       return Kind::System;
        default:                return Kind::Other;
        }
    }

    std::string PortTypeName(uint8_t type)
    {
        switch (type)
        {
        case kPortMasterLeague: return "ML";
        case kPortLegend:       return "BL";
        case kPortSystem:       return "SYSTEM";
        default:                break;
        }
        char name[8];
        std::snprintf(name, sizeof name, "0x%02X", type);
        return name;
    }
}

namespace
{
    void BlockKey(const uint8_t rolling[64], uint64_t param, uint8_t out[64])
    {
        for (int i = 0; i < 64; i += 8)
            Put32(out + i, Read32(rolling + i) ^ uint32_t(param)),
            Put32(out + i + 4, Read32(rolling + i + 4) ^ uint32_t(param >> 32));
    }

    void RollingKey(const uint8_t plain[kEncryptionHeader], uint8_t out[64])
    {
        std::memcpy(out, plain, 64);
        for (int i = 0; i < 256; i++) out[i & 63] ^= plain[64 + i];
    }

    void CryptEncryptionHeader(const uint8_t in[kEncryptionHeader], const uint8_t* master, uint8_t out[kEncryptionHeader])
    {
        const std::vector<uint8_t> shuffled = ShuffleKey(master);
        uint8_t key[64];
        for (int i = 0; i < 64; i++) key[i] = in[256 + i] ^ shuffled[i];
        std::memcpy(out, in, kEncryptionHeader);
        Crypt(key, out, kEncryptionHeader);
        std::memcpy(out + 256, in + 256, 64);   // the seed stays in clear
    }
}

bool File::Open(const std::string& path, std::string& error)
{
    FILE* file = std::fopen(path.c_str(), "rb");
    if (!file) { error = "cannot open " + path; return false; }
    std::fseek(file, 0, SEEK_END);
    const long length = std::ftell(file);
    std::fseek(file, 0, SEEK_SET);
    if (length <= 0 || uint64_t(length) > kMaxSave)
    {
        std::fclose(file);
        error = "the save is empty or too large";
        return false;
    }
    std::vector<uint8_t> bytes;
    bytes.resize(size_t(length));
    const size_t got = std::fread(bytes.data(), 1, bytes.size(), file);
    std::fclose(file);
    if (got != bytes.size()) { error = "the save could not be read whole"; return false; }

    if (!OpenBytes(std::move(bytes), error))
    {
        // A console build may write the EDIT data without the PC container.
        std::string name = path;
        const size_t slash = name.find_last_of("/\\");
        if (slash != std::string::npos) name = name.substr(slash + 1);
        const bool career = name.rfind("ML", 0) == 0 || name.rfind("BL", 0) == 0;
        if (!career) return false;
        FILE* again = std::fopen(path.c_str(), "rb");
        if (!again) return false;
        std::vector<uint8_t> raw;
        raw.resize(size_t(length));
        const size_t n = std::fread(raw.data(), 1, raw.size(), again);
        std::fclose(again);
        if (n != raw.size()) return false;
        summary = Summary{};
        summary.kind = name.rfind("ML", 0) == 0 ? Kind::MasterLeague : Kind::Legend;
        data = std::move(raw);
        encrypted = false;
        encryptedBytes = data;
        RefreshSummary();
        summary.open = true;
        error.clear();
    }
    return true;
}

bool File::OpenBytes(std::vector<uint8_t> bytes, std::string& error)
{
    summary = Summary{};
    encryptedBytes = std::move(bytes);
    encrypted = true;
    if (Decrypt(error)) return true;

    // The title's own save, as the port writes it: an 80-byte header and the
    // data, with no container and nothing encrypted.
    if (PortLayout(encryptedBytes))
    {
        portType = encryptedBytes[0];
        portHeader.assign(encryptedBytes.begin(), encryptedBytes.begin() + kPortHeader);
        data.assign(encryptedBytes.begin() + kPortHeader, encryptedBytes.end());
        encrypted = false;
        portSave = true;
        summary.kind = PortKind(portType);
        RefreshSummary();
        summary.open = true;
        error.clear();
        return true;
    }

    // Not a container: an unencrypted EDIT file (data.dat itself).
    data = encryptedBytes;
    encrypted = false;
    if (LooksLikeEdit())
    {
        summary.kind = Kind::Edit;
        summary.fileType = "EDIT";
        encryptedBytes = data;
        RefreshSummary();
        summary.open = true;
        error.clear();
        return true;
    }
    data.clear();
    return false;
}

bool File::Decrypt(std::string& error)
{
    const std::vector<uint8_t>& in = encryptedBytes;
    if (in.size() < kEncryptionHeader + kFileHeader)
    {
        error = "not a PES 2017 save (too small)";
        return false;
    }

    uint8_t plainHeader[kEncryptionHeader];
    CryptEncryptionHeader(in.data(), MasterKey(), plainHeader);
    uint8_t rolling[64];
    RollingKey(plainHeader, rolling);

    uint8_t headerKey[64];
    BlockKey(rolling, kFileHeader, headerKey);
    fileHeader.assign(in.begin() + kEncryptionHeader, in.begin() + kEncryptionHeader + kFileHeader);
    Crypt(headerKey, fileHeader.data(), fileHeader.size());

    uint32_t dataSize, logoSize, descriptionSize, serialChars;
    HeaderSizes(fileHeader.data(), dataSize, logoSize, descriptionSize, serialChars);
    const uint64_t expected = uint64_t(kEncryptionHeader) + kFileHeader + descriptionSize + logoSize + dataSize +
                              uint64_t(serialChars) * 2;
    if (expected != in.size())
    {
        error = "not a PES 2017 save (its sizes do not add up)";
        return false;
    }

    const std::string type = CString(fileHeader.data() + 144, 32);
    if (type.empty())
    {
        error = "not a PES 2017 save (no file type)";
        return false;
    }

    size_t pos = kEncryptionHeader + kFileHeader;
    auto take = [&](size_t length, uint64_t param) {
        std::vector<uint8_t> block(in.begin() + pos, in.begin() + pos + length);
        uint8_t key[64];
        BlockKey(rolling, param, key);
        Crypt(key, block.data(), block.size());
        pos += length;
        return block;
    };

    description = take(descriptionSize, 0);
    logo = take(logoSize, 1);
    data = take(dataSize, 2);
    serial = take(uint64_t(serialChars) * 2, 3);
    encryptionHeader.assign(plainHeader, plainHeader + kEncryptionHeader);

    if (type == "EDIT") summary.kind = Kind::Edit;
    else if (type == "ML" || type.rfind("ML", 0) == 0) summary.kind = Kind::MasterLeague;
    else if (type == "BL" || type.rfind("BL", 0) == 0) summary.kind = Kind::Legend;
    else if (type == "SYSTEM") summary.kind = Kind::System;
    else summary.kind = Kind::Other;

    RefreshSummary();
    summary.open = true;
    summary.encrypted = true;
    error.clear();
    return true;
}

bool File::LooksLikeEdit() const
{
    if (data.size() < kTeamStart + kTeamSize) return false;
    const uint16_t teams = Read16(data.data() + 0x60);
    if (teams == 0 || teams > 2048) return false;
    if (uint64_t(kTeamStart) + uint64_t(teams) * kTeamSize > data.size()) return false;
    // A real EDIT file starts with a small version word and has a team name.
    const std::string name = CString(data.data() + kTeamStart + kTeamName, 70);
    const std::string player = CString(data.data() + kEditHeader + kPlayerName, 46);
    return !player.empty() || (!name.empty() && name[0] >= 32 && name[0] < 127);
}

void File::RefreshSummary()
{
    summary.encrypted = encrypted;
    summary.fileSize = uint32_t(encryptedBytes.size());
    summary.dataSize = uint32_t(data.size());
    if (encrypted)
    {
        summary.fileType = CString(fileHeader.data() + 144, 32);
        summary.description = CString(description.data(), description.size());
        std::string utf16;
        for (size_t i = 0; i + 1 < serial.size(); i += 2)
        {
            const uint16_t c = Read16(serial.data() + i);
            if (!c) break;
            if (c < 0x80) utf16.push_back(char(c));
            else utf16.push_back('?');
        }
        summary.serial = utf16;
    }
    else if (portSave)
    {
        summary.fileType = PortTypeName(portType);
    }
    else
    {
        summary.fileType = summary.kind == Kind::Edit ? "EDIT" : "raw";
    }
    if (summary.kind == Kind::Edit && data.size() >= kTeamStart)
    {
        summary.players = int(kPlayerCount);
        summary.teams = Read16(data.data() + 0x60);
    }
}

bool File::EditReady() const
{
    if (summary.kind != Kind::Edit || data.size() < kTeamStart + kTeamSize) return false;
    const uint16_t teams = Read16(data.data() + 0x60);
    return teams > 0 && teams <= 2048 && uint64_t(kTeamStart) + uint64_t(teams) * kTeamSize <= data.size();
}

int File::PlayerCount() const { return EditReady() ? int(kPlayerCount) : 0; }

int File::TeamCount() const
{
    if (!EditReady()) return 0;
    return Read16(data.data() + 0x60);
}

int File::ReadBits(size_t byte, int startBit, int bits) const
{
    int output = 0, bit = startBit, bytesAdvanced = 0, current = int(byte);
    for (int i = 0; i < bits; i++)
    {
        if (bit == 8) { bit = 0; current++; }
        if (i % 8 == 0 && i > 0) bytesAdvanced++;
        const int shift = bit - (i % 8);
        const uint8_t value = data[size_t(current)];
        if (shift >= 0) output += ((value >> shift) & (1 << (i % 8))) << (bytesAdvanced * 8);
        else output += ((value << -shift) & (1 << (i % 8))) << (bytesAdvanced * 8);
        bit++;
    }
    return output;
}

void File::WriteBits(size_t byte, int startBit, int bits, int value)
{
    int bit = startBit, bytesAdvanced = 0, current = int(byte);
    uint8_t byteValue = data[size_t(current)];
    for (int i = 0; i < bits; i++)
    {
        if (bit == 8)
        {
            bit = 0;
            data[size_t(current)] = byteValue;
            current++;
            byteValue = data[size_t(current)];
        }
        if (i % 8 == 0 && i > 0) bytesAdvanced++;
        const int shift = (i % 8) - bit;
        const uint8_t mask = uint8_t(1u << bit);
        if (shift >= 0)
            byteValue = uint8_t((byteValue & ~mask) + ((((unsigned)value >> (bytesAdvanced * 8)) >> shift) & mask));
        else
            byteValue = uint8_t((byteValue & ~mask) + ((((unsigned)value >> (bytesAdvanced * 8)) << -shift) & mask));
        bit++;
    }
    data[size_t(current)] = byteValue;
}

bool File::ReadPlayer(int index, uint32_t& id, std::string& name, std::string& shirtName,
                      std::vector<int>& values) const
{
    if (!EditReady() || index < 0 || index >= int(kPlayerCount)) return false;
    const size_t base = kEditHeader + size_t(index) * kPlayerSize;
    if (!InBounds(base, kPlayerSize)) return false;
    id = Read32(data.data() + base);
    name = CString(data.data() + base + kPlayerName, 46);
    shirtName = CString(data.data() + base + kPlayerShirt, 18);
    values.clear();
    for (const Field& field : kFields)
        values.push_back(ReadBits(base + field.byte, field.bit, field.bits));
    return true;
}

bool File::WriteField(int index, const std::string& key, int value, std::string& error)
{
    if (!EditReady() || index < 0 || index >= int(kPlayerCount)) { error = "no such player"; return false; }
    for (const Field& field : kFields)
    {
        if (key != field.key) continue;
        if (value < 0 || value >= (1 << field.bits)) { error = "the value does not fit the field"; return false; }
        const size_t base = kEditHeader + size_t(index) * kPlayerSize;
        WriteBits(base + field.byte, field.bit, field.bits, value);
        return true;
    }
    error = "unknown field: " + key;
    return false;
}

bool File::WriteText(int index, const std::string& key, const std::string& value, std::string& error)
{
    if (!EditReady() || index < 0 || index >= int(kPlayerCount)) { error = "no such player"; return false; }
    size_t offset, capacity;
    if (key == "name") { offset = kPlayerName; capacity = 46; }
    else if (key == "shirtName") { offset = kPlayerShirt; capacity = 18; }
    else { error = "unknown text field: " + key; return false; }
    if (value.size() >= capacity) { error = "the text is longer than the save allows"; return false; }
    uint8_t* target = data.data() + kEditHeader + size_t(index) * kPlayerSize + offset;
    std::memset(target, 0, capacity);
    std::memcpy(target, value.data(), value.size());
    return true;
}

bool File::ReadTeam(int index, uint32_t& id, uint32_t& manager, std::string& name,
                    std::string& shortName) const
{
    if (!EditReady() || index < 0 || index >= TeamCount()) return false;
    const size_t base = kTeamStart + size_t(index) * kTeamSize;
    if (!InBounds(base, kTeamSize)) return false;
    id = Read32(data.data() + base);
    manager = Read32(data.data() + base + 4);
    name = CString(data.data() + base + kTeamName, 70);
    shortName = CString(data.data() + base + kTeamShort, 4);
    return true;
}

bool File::WriteTeam(int index, const std::string& key, const std::string& value, std::string& error)
{
    if (!EditReady() || index < 0 || index >= TeamCount()) { error = "no such team"; return false; }
    size_t offset, capacity;
    if (key == "name") { offset = kTeamName; capacity = 70; }
    else if (key == "shortName") { offset = kTeamShort; capacity = 4; }
    else { error = "unknown team field: " + key; return false; }
    if (value.size() >= capacity) { error = "the text is longer than the save allows"; return false; }
    uint8_t* target = data.data() + kTeamStart + size_t(index) * kTeamSize + offset;
    std::memset(target, 0, capacity);
    std::memcpy(target, value.data(), value.size());
    return true;
}

bool File::CareerReady() const
{
    return portSave && (summary.kind == Kind::MasterLeague || summary.kind == Kind::Legend) &&
           data.size() >= kCareerTeamSlots * kCareerTeamSize;
}

int File::CareerTeamCount() const { return CareerReady() ? int(kCareerTeamSlots) : 0; }

bool File::ReadCareerTeam(int slot, CareerTeam& team) const
{
    if (!CareerReady() || slot < 0 || slot >= int(kCareerTeamSlots)) return false;
    const size_t base = size_t(slot) * kCareerTeamSize;
    if (!InBounds(base, kCareerTeamSize)) return false;

    const uint32_t first = ReadBe32(data.data() + base);
    if (first == 0xFFFFFFFFu) return false;   // an unused table slot
    team.id = uint16_t(first & 0xFFFFu);
    team.name = CString(data.data() + base + kCareerTeamName, kCareerTeamShort - kCareerTeamName);
    team.shortName = CString(data.data() + base + kCareerTeamShort, 4);

    team.squad.clear();
    for (size_t i = 0; i < kCareerSquadSlots; i++)
    {
        const size_t at = base + kCareerSquad + i * kCareerSquadEntry;
        if (ReadBe16(data.data() + at) == 0xFFFF) continue;   // an unused squad slot
        const uint32_t word = ReadBe32(data.data() + at + 4);
        if (word == 0) continue;
        CareerPlayer player;
        player.id = word & kCareerPlayerIdMask;
        player.flags = word & ~kCareerPlayerIdMask;
        team.squad.push_back(player);
    }
    return true;
}

std::vector<uint32_t> File::FindValue(uint32_t value, size_t limit) const
{
    std::vector<uint32_t> found;
    if (limit == 0) limit = 200;
    for (size_t i = 0; i + 4 <= data.size() && found.size() < limit; i++)
        if (Read32(data.data() + i) == value) found.push_back(uint32_t(i));
    // The port's saves are the Xbox 360 title's, and the 360 is big-endian: the
    // same value is stored the other way round, so both orders are reported.
    if (portSave && found.size() < limit)
    {
        const uint32_t swapped = (value >> 24) | ((value >> 8) & 0x0000FF00u) |
                                 ((value << 8) & 0x00FF0000u) | (value << 24);
        for (size_t i = 0; i + 4 <= data.size() && found.size() < limit; i++)
            if (Read32(data.data() + i) == swapped) found.push_back(uint32_t(i));
        std::sort(found.begin(), found.end());
        found.erase(std::unique(found.begin(), found.end()), found.end());
    }
    return found;
}

bool File::Patch(uint32_t offset, const std::vector<uint8_t>& bytes, std::string& error)
{
    if (bytes.empty()) { error = "nothing to write"; return false; }
    if (bytes.size() > 4096) { error = "too many bytes at once"; return false; }
    if (!InBounds(offset, bytes.size())) { error = "that range is outside the save data"; return false; }
    std::memcpy(data.data() + offset, bytes.data(), bytes.size());
    return true;
}

std::vector<uint8_t> File::Encrypt(std::string& error) const
{
    // The port's save is the title's header and data; it is written back the
    // way it was read, with the header untouched.
    if (portSave)
    {
        std::vector<uint8_t> out = portHeader;
        out.insert(out.end(), data.begin(), data.end());
        error.clear();
        return out;
    }
    if (!encrypted)
    {
        error.clear();
        return data;
    }
    if (fileHeader.size() != kFileHeader) { error = "the save header is missing"; return {}; }
    if (serial.size() % 2) { error = "the serial is odd-sized"; return {}; }

    std::vector<uint8_t> header = fileHeader;
    Put32(header.data() + 64, uint32_t(data.size()));
    Put32(header.data() + 68, uint32_t(logo.size()));
    Put32(header.data() + 72, uint32_t(description.size()));
    Put32(header.data() + 76, uint32_t(serial.size() / 2));

    const uint64_t total = uint64_t(kEncryptionHeader) + kFileHeader + description.size() + logo.size() +
                           data.size() + serial.size();
    if (total > kMaxSave) { error = "the save would be too large"; return {}; }

    uint8_t plain[kEncryptionHeader];
    std::memcpy(plain, encryptionHeader.data(), kEncryptionHeader);
    uint8_t enc[kEncryptionHeader];
    CryptEncryptionHeader(plain, MasterKey(), enc);
    uint8_t rolling[64];
    RollingKey(plain, rolling);

    std::vector<uint8_t> out;
    out.reserve(size_t(total));
    out.insert(out.end(), enc, enc + kEncryptionHeader);
    auto append = [&](const std::vector<uint8_t>& block, uint64_t param) {
        const size_t start = out.size();
        out.insert(out.end(), block.begin(), block.end());
        uint8_t key[64];
        BlockKey(rolling, param, key);
        Crypt(key, out.data() + start, block.size());
    };
    append(header, kFileHeader);
    append(description, 0);
    append(logo, 1);
    append(data, 2);
    append(serial, 3);
    error.clear();
    return out;
}

bool File::Commit(const std::string& path, std::string& error) const
{
    if (!summary.open) { error = "no save is open"; return false; }
    std::vector<uint8_t> bytes = Encrypt(error);
    if (bytes.empty() && !data.empty()) return false;

    const std::string temp = path + ".save-editor.tmp";
    FILE* file = std::fopen(temp.c_str(), "wb");
    if (!file) { error = "cannot write beside the save"; return false; }
    const size_t written = std::fwrite(bytes.data(), 1, bytes.size(), file);
    const int closed = std::fclose(file);
    if (written != bytes.size() || closed != 0)
    {
        std::remove(temp.c_str());
        error = "the edited save could not be written";
        return false;
    }

    // What will replace the player's file has to open again, as the same kind,
    // with the same payload. A bad edit stops here and the original stays.
    File check;
    std::string why;
    if (!check.Open(temp, why) || !check.Valid() || check.GetKind() != summary.kind ||
        check.Data().size() != data.size())
    {
        std::remove(temp.c_str());
        error = "the edited save did not validate (" + why + ")";
        return false;
    }
    if (std::rename(temp.c_str(), path.c_str()) != 0)
    {
        std::remove(temp.c_str());
        error = "the edited save could not replace the original";
        return false;
    }
    error.clear();
    return true;
}
}
